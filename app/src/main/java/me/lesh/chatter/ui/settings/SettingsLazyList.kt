package me.lesh.chatter.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * A page of tile groups that looks like [SettingsGroup]s below each other, for lists that can grow
 * to hundreds of rows: only the rows in sight are composed. Its page scrolls itself; see
 * [me.lesh.chatter.ui.SettingsPageScaffold].
 */
@Composable
internal fun SettingsLazyList(build: LazyGroups.() -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
    ) {
        // The list holds on to its first row. Without this one, a row or group arriving above the
        // others would stay out of sight past the top.
        item(key = "top") { Spacer(Modifier.height(8.dp)) }
        LazyGroups(this).build()
    }
}

internal class LazyGroups(private val list: LazyListScope) {
    private var isFirst = true
    private val groupKeys = UniqueKeys()

    /** Groups are told apart by their [title], not their place, so one arriving above leaves the others' rows as they are. */
    fun group(title: Int? = null, build: LazyTiles.() -> Unit) {
        val gap = if (isFirst) 0.dp else 24.dp
        isFirst = false
        val group = groupKeys.of("$title")
        list.item(key = "title:$group", contentType = "title") {
            Column(Modifier.padding(top = gap)) { if (title != null) GroupTitle(title, hint = null) }
        }
        val tiles = LazyTiles().apply(build).tiles
        val places = tiles.withUniqueKeys { "tile:$group:${it.key}" }
        list.items(places, key = { it.key }, contentType = { it.item.kind }) { place ->
            Box(Modifier.animateItem().padding(top = if (place.index == 0) 0.dp else TILE_GAP)) {
                Tile(place.index, tiles.size, groupGlow = 0f, revealed = false, place.item.content)
            }
        }
    }
}

internal class LazyTiles {
    class LazyTile(val key: String, val kind: String, val content: @Composable () -> Unit)

    val tiles = ArrayList<LazyTile>()

    fun tile(key: String, content: @Composable () -> Unit) {
        tiles += LazyTile(key, key, content)
    }

    /** One tile for each of [items], all of the same [kind], which names them and lets their rows be reused. */
    fun <T> tiles(kind: String, items: List<T>, key: (T) -> String, content: @Composable (T) -> Unit) {
        items.mapTo(tiles) { LazyTile("$kind:${key(it)}", kind) { content(it) } }
    }
}

internal class KeyedPlace<T>(val key: String, val index: Int, val item: T)

/**
 * Each item with its place and key. Keys can repeat: Twitch can send a channel twice when follows
 * change between two pages.
 */
internal fun <T> List<T>.withUniqueKeys(key: (T) -> String): List<KeyedPlace<T>> {
    val keys = UniqueKeys()
    return mapIndexed { i, item -> KeyedPlace(keys.of(key(item)), i, item) }
}

/** Gives a key that repeats a number, as a lazy list crashes on two of the same. */
internal class UniqueKeys {
    private val taken = HashSet<String>()

    fun of(wanted: String): String {
        var free = wanted
        var copy = 1
        while (!taken.add(free)) free = "$wanted#${++copy}"
        return free
    }
}
