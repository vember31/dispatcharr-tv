# syntax=docker/dockerfile:1

FROM golang:1.27-alpine AS build

WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
ARG VERSION=dev
ARG COMMIT=unknown
RUN CGO_ENABLED=0 go build -trimpath \
    -ldflags "-s -w -X github.com/vember31/dispatcharr-tv/server/internal/version.Version=${VERSION} -X github.com/vember31/dispatcharr-tv/server/internal/version.Commit=${COMMIT}" \
    -o /out/tv-bff ./cmd/tv-bff

FROM gcr.io/distroless/static-debian12:nonroot

COPY --from=build /out/tv-bff /tv-bff
USER nonroot:nonroot
EXPOSE 8080 9090
ENTRYPOINT ["/tv-bff"]
