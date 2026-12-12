package com.domenota.medialoader.data.privatevault

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal class PrivateMoveBatch {
    private val count = MutableStateFlow(0)
    val active = count.asStateFlow()
    suspend fun <T> run(action: suspend () -> T): T {
        count.update { it + 1 }
        try { return action() }
        finally { count.update { it - 1 } }
    }
}
