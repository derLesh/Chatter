package me.lesh.chatter.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.autoSaver
import androidx.compose.runtime.saveable.rememberSaveable

/**
 * [rememberSaveable] for what is typed into a form about [target], such as a login.
 *
 * If a form does not come back after Android recreated the screen, its text stays saved for whatever
 * is shown at the same place next, here the form for someone else. So the target is part of the
 * place. As an input of [rememberSaveable] it would not help: restoring does not compare inputs.
 */
@Composable
internal fun <T> rememberSaveableFor(
    target: Any,
    stateSaver: Saver<T, out Any> = autoSaver(),
    init: () -> MutableState<T>,
): MutableState<T> = key(target) { rememberSaveable(stateSaver = stateSaver, init = init) }
