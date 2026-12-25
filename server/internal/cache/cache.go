package cache

import (
	"context"
	"log/slog"
	"strconv"
	"sync"
	"time"

	"github.com/redis/go-redis/v9"
)

// Cache is a small Redis (Dragonfly) wrapper with an in-process fallback.
// The BFF only ever stores regenerable data here: EPG/window snapshots,
// channel summaries, recordings lists, playback tokens and OIDC userinfo.
// Durable application state lives in Postgres.
//
// If Redis is unreachable the BFF keeps serving from Dispatcharr directly; only
// cross-replica HLS session lookups degrade (the playlist handler re-resolves
// the upstream HLS session when a mapping is missing).
type Cache struct {
	redis  *redis.Client
	mem    *memoryCache
	logger *slog.Logger
}

func New(redisURL string, logger *slog.Logger) (*Cache, error) {
	c := &Cache{mem: newMemoryCache(), logger: logger}
	if redisURL == "" {
		return c, nil
	}
	opts, err := redis.ParseURL(redisURL)
	if err != nil {
		return nil, err
	}
	opts.DialTimeout = 2 * time.Second
	opts.ReadTimeout = 1500 * time.Millisecond
	opts.WriteTimeout = 1500 * time.Millisecond
	opts.MaxRetries = 1
	c.redis = redis.NewClient(opts)
	return c, nil
}

func (c *Cache) Close() error {
	if c.redis != nil {
		return c.redis.Close()
	}
	return nil
}

func (c *Cache) Ping(ctx context.Context) error {
	if c.redis != nil {
		return c.redis.Ping(ctx).Err()
	}
	return nil
}

func (c *Cache) RedisEnabled() bool { return c.redis != nil }

func (c *Cache) Get(ctx context.Context, key string) (string, bool) {
	if c.redis != nil {
		val, err := c.redis.Get(ctx, key).Result()
		if err == nil {
			return val, true
		}
		if err != redis.Nil {
			c.logger.Debug("cache get failed", "key", key, "error", err)
		}
	}
	return c.mem.Get(key)
}

func (c *Cache) Set(ctx context.Context, key, value string, ttl time.Duration) {
	if c.redis != nil {
		if err := c.redis.Set(ctx, key, value, ttl).Err(); err != nil {
			c.logger.Debug("cache set failed", "key", key, "error", err)
			c.mem.Set(key, value, ttl)
		}
		return
	}
	c.mem.Set(key, value, ttl)
}

func (c *Cache) Del(ctx context.Context, keys ...string) {
	if c.redis != nil {
		if err := c.redis.Del(ctx, keys...).Err(); err != nil {
			c.logger.Debug("cache del failed", "error", err)
		}
	}
	c.mem.Del(keys...)
}

// Incr increments a version counter. Falls back to the in-process counter when
// Redis is absent or unavailable.
func (c *Cache) Incr(ctx context.Context, key string) int64 {
	if c.redis != nil {
		val, err := c.redis.Incr(ctx, key).Result()
		if err == nil {
			return val
		}
		c.logger.Debug("cache incr failed", "key", key, "error", err)
	}
	return c.mem.Incr(key)
}

// Version returns the current value of a version counter (0 when unset).
func (c *Cache) Version(ctx context.Context, key string) int64 {
	s, ok := c.Get(ctx, key)
	if !ok {
		return 0
	}
	v, err := strconv.ParseInt(s, 10, 64)
	if err != nil {
		return 0
	}
	return v
}

type memItem struct {
	value   string
	expires time.Time
}

type memoryCache struct {
	mu    sync.Mutex
	items map[string]memItem
}

func newMemoryCache() *memoryCache {
	return &memoryCache{items: make(map[string]memItem)}
}

func (m *memoryCache) Get(key string) (string, bool) {
	m.mu.Lock()
	defer m.mu.Unlock()
	it, ok := m.items[key]
	if !ok {
		return "", false
	}
	if !it.expires.IsZero() && time.Now().After(it.expires) {
		delete(m.items, key)
		return "", false
	}
	return it.value, true
}

func (m *memoryCache) Set(key, value string, ttl time.Duration) {
	m.mu.Lock()
	defer m.mu.Unlock()
	var exp time.Time
	if ttl > 0 {
		exp = time.Now().Add(ttl)
	}
	m.items[key] = memItem{value: value, expires: exp}
}

func (m *memoryCache) Del(keys ...string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	for _, k := range keys {
		delete(m.items, k)
	}
}

func (m *memoryCache) Incr(key string) int64 {
	m.mu.Lock()
	defer m.mu.Unlock()
	var cur int64
	if it, ok := m.items[key]; ok {
		cur, _ = strconv.ParseInt(it.value, 10, 64)
	}
	cur++
	m.items[key] = memItem{value: strconv.FormatInt(cur, 10)}
	return cur
}
