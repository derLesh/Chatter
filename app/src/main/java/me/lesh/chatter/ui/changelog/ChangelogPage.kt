package me.lesh.chatter.ui.changelog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import me.lesh.chatter.R
import me.lesh.chatter.changelog.Highlight
import me.lesh.chatter.changelog.Level
import me.lesh.chatter.changelog.Release

/** Level labels for readers of the changelog. */
private val LEVEL_LABELS = mapOf(
    Level.Major to R.string.changelog_major,
    Level.Minor to R.string.changelog_minor,
    Level.Patch to R.string.changelog_patch,
)

/**
 * All releases, newest first, one card each. Reached from the about page; the update sheet uses the
 * same cards.
 */
@Composable
fun ChangelogPage(releases: List<Release>, currentVersion: String) {
    if (releases.isEmpty()) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                stringResource(R.string.changelog_empty),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(20.dp),
            )
        }
        return
    }
    releases.forEach { release ->
        ReleaseCard(release, isCurrent = release.version.toString() == currentVersion)
    }
}

/**
 * One release: version, date and changes. A release with highlights shows them and keeps the full
 * list behind a button, so a long release does not bury what is new.
 */
@Composable
fun ReleaseCard(release: Release, isCurrent: Boolean = false) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    release.version.toString(),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                // Marks the running version.
                if (isCurrent) {
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(
                            stringResource(R.string.changelog_installed),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            if (release.date.isNotEmpty()) {
                Text(
                    release.date,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (release.highlights.isEmpty()) {
                ChangeGroups(release)
            } else {
                Highlights(release.highlights)
                var showAll by rememberSaveable(release.version.toString()) { mutableStateOf(false) }
                val count = release.groups.sumOf { it.entries.size }
                if (showAll) {
                    ChangeGroups(release)
                } else if (count > 0) {
                    TextButton(onClick = { showAll = true }, modifier = Modifier.padding(top = 4.dp)) {
                        Text(pluralStringResource(R.plurals.changelog_show_all, count, count))
                    }
                }
            }
        }
    }
}

@Composable
private fun Highlights(highlights: List<Highlight>) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(top = 16.dp),
    ) {
        highlights.forEach { highlight ->
            Row {
                Text("•", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Text(
                    buildAnnotatedString {
                        val hasDetail = highlight.detail.isNotEmpty()
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                            append(if (hasDetail) "${highlight.title}." else highlight.title)
                        }
                        if (hasDetail) append(" ${highlight.detail}")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

/** Every change of [release], under the heading of its level. */
@Composable
private fun ChangeGroups(release: Release) {
    release.groups.forEach { group ->
        // Entries without a level get no heading.
        val label = LEVEL_LABELS[group.level]
        if (label != null) {
            Text(
                stringResource(label),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
            )
        } else {
            Spacer(Modifier.height(12.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            group.entries.forEach { entry ->
                Row {
                    Text("•", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(8.dp))
                    Text(entry, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
