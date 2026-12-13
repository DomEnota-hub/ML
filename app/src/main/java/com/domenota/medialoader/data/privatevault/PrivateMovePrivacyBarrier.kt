package com.domenota.medialoader.data.privatevault

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

internal suspend fun awaitPrivateMovePrivacy(committedIds: Set<String>, observed: StateFlow<Set<String>?>): Set<String> =
    observed.filterNotNull().first { it.containsAll(committedIds) }
