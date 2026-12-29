package com.nuvio.tv.updater

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// True from the press on Install until the user cancels, the install fails over to the system installer, or the app is closed for the update.
internal object UpdateInstallProgress {
    private val state = MutableStateFlow(false)
    val installing: StateFlow<Boolean> = state.asStateFlow()

    fun start() {
        state.value = true
    }

    fun finish() {
        state.value = false
    }
}
