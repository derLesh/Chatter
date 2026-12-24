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

    /** Groups are told apart by their [title], of which one may be missing. */
    fun group(title: Int? = null, build: LazyTiles.() -> Unit) {
        val gap = if (isFirst) 0.dp else 24.dp
        isFirst = false
        list.item(key = "title:$title", contentType = "title") {
            Column(Modifier.padding(top = gap)) { if (title != null) GroupTitle(title, hint = null) }
        }
        val tiles = LazyTiles().apply(build).tiles
        val places = tiles.withUniqueKeys { "tile:$title:${it.key}" }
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
 * Each item with its place and key. A key that repeats gets a number, as the list crashes on two of
 * the same: Twitch can send a channel twice when follows change between two pages.
 */
internal fun <T> List<T>.withUniqueKeys(key: (T) -> String): List<KeyedPlace<T>> {
    val seen = HashSet<String>(size * 2)
    return mapIndexed { i, item ->
        val wanted = key(item)
        var free = wanted
        var copy = 1
        while (!seen.add(free)) free = "$wanted#${++copy}"
        KeyedPlace(free, i, item)
    }
}
