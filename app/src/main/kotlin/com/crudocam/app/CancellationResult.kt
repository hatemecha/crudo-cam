package com.crudocam.app

import kotlinx.coroutines.CancellationException

suspend inline fun <T> resultUnlessCancelled(block: suspend () -> T): Result<T> {
    return try {
        Result.success(block())
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Throwable) {
        Result.failure(failure)
    }
}
