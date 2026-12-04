package me.lesh.chatter.settings

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.emotes.EmoteProvider

/**
 * Writes which of all values are missing from a set of what is on, so one added to the app after
 * the backup starts on when it is restored.
 */
abstract class OffList<E : Enum<E>>(private val all: List<E>) : KSerializer<Set<E>> {
    private val names = ListSerializer(String.serializer())
    override val descriptor: SerialDescriptor = names.descriptor

    override fun serialize(encoder: Encoder, value: Set<E>) =
        encoder.encodeSerializableValue(names, (all - value).map { it.name })

    override fun deserialize(decoder: Decoder): Set<E> {
        val off = decoder.decodeSerializableValue(names)
        return all.filterTo(LinkedHashSet()) { it.name !in off }
    }

    object Bots : OffList<Bot>(Bot.entries)
    object Badges : OffList<BadgeProvider>(BadgeProvider.entries)
    object Emotes : OffList<EmoteProvider>(EmoteProvider.entries)
    object SpecialMessages : OffList<SpecialMessage>(SpecialMessage.entries)
}

/**
 * This value without what cannot be read as [type], such as a choice another version of the app
 * has; null if nothing is left. A field left out starts with its default.
 *
 * An object in a list is read [whole] or not at all: a rule whose action is unknown would do
 * something else with the default one.
 */
internal fun JsonElement.readableAs(type: SerialDescriptor, whole: Boolean = false): JsonElement? {
    if (this is JsonNull) return takeIf { type.isNullable }
    return when (type.kind) {
        StructureKind.CLASS -> (this as? JsonObject)?.let { readableFields(it, type, whole) }
        StructureKind.LIST -> (this as? JsonArray)?.let { list ->
            val item = type.getElementDescriptor(0)
            JsonArray(list.mapNotNull { it.readableAs(item, whole = true) })
        }
        StructureKind.MAP -> (this as? JsonObject)?.let { map ->
            val key = type.getElementDescriptor(0)
            val value = type.getElementDescriptor(1)
            val readable = LinkedHashMap<String, JsonElement>()
            for ((name, element) in map) {
                if (JsonPrimitive(name).readableAs(key) != null) element.readableAs(value)?.let { readable[name] = it }
            }
            JsonObject(readable)
        }
        else -> (this as? JsonPrimitive)?.takeIf { it.isReadableAs(type) }
    }
}

private fun readableFields(written: JsonObject, type: SerialDescriptor, whole: Boolean): JsonObject? {
    val readable = LinkedHashMap<String, JsonElement>()
    for ((name, value) in written) {
        val index = type.getElementIndex(name)
        if (index == CompositeDecoder.UNKNOWN_NAME) continue
        val field = value.readableAs(type.getElementDescriptor(index))
        if (field != null) readable[name] = field else if (whole) return null
    }
    val complete = (0 until type.elementsCount).all { type.isElementOptional(it) || type.getElementName(it) in readable }
    return if (complete) JsonObject(readable) else null
}

private fun JsonPrimitive.isReadableAs(type: SerialDescriptor): Boolean = when (type.kind) {
    SerialKind.ENUM -> isString && type.getElementIndex(content) != CompositeDecoder.UNKNOWN_NAME
    PrimitiveKind.STRING -> isString
    PrimitiveKind.BOOLEAN -> booleanOrNull != null
    PrimitiveKind.INT -> intOrNull != null
    PrimitiveKind.LONG -> longOrNull != null
    PrimitiveKind.FLOAT -> floatOrNull?.isFinite() == true
    else -> true
}
