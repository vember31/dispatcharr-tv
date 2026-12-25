package xyz.vember31.tv.data

fun Throwable.userMessage(): String = when (this) {
    is UnauthorizedException -> "Your session has expired. Switch profile and sign in again."
    is ApiException -> message.ifBlank { "The server rejected the request" }
    is java.io.IOException -> "Network error. Check that the TV server is reachable."
    else -> message?.takeIf { it.isNotBlank() } ?: "Something went wrong"
}
