package me.lesh.chatter.ui

import androidx.compose.runtime.saveable.SaveableStateHolder

/**
 * Forgets the state of [key], also while its content is still sliding away. One
 * [SaveableStateHolder.removeState] then only keeps the content from being saved once more; what was
 * saved when the user last left the app goes with the second one.
 */
fun SaveableStateHolder.forget(key: Any) {
    removeState(key)
    removeState(key)
}
