@file:OptIn(ExperimentalSerializationApi::class)

package lol.simeon.kocon.mapping

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import lol.simeon.kocon.UnknownKey
import lol.simeon.kocon.tree.HoconValue
import lol.simeon.kocon.tree.HoconValue.HoconList
import lol.simeon.kocon.tree.HoconValue.HoconNull
import lol.simeon.kocon.tree.HoconValue.HoconObject
import lol.simeon.kocon.tree.HoconValue.HoconScalar

private const val MAX_RENDERED = 80
private const val ELLIPSIS = "..."

/**
 * Every key path in [node] that [descriptor] does not declare, in file order, with `dropped = false`.
 * Map keys are data, so only their values are checked. [node] must already decode with [descriptor].
 */
internal fun findUnknownKeys(descriptor: SerialDescriptor, node: HoconValue, path: String = ""): List<UnknownKey> {
    if (descriptor.isInline) return findUnknownKeys(descriptor.getElementDescriptor(0), node, path)
    return when (node) {
        is HoconList if descriptor.kind == StructureKind.LIST ->
            node.items.flatMapIndexed { i, item ->
                findUnknownKeys(descriptor.getElementDescriptor(0), item, "$path[$i]")
            }
        is HoconObject -> when (descriptor.kind) {
            StructureKind.MAP -> node.entries.flatMap { (key, value) ->
                findUnknownKeys(descriptor.getElementDescriptor(1), value, join(path, key))
            }
            StructureKind.CLASS, StructureKind.OBJECT -> unknownInClass(descriptor, node, path)
            PolymorphicKind.SEALED -> unknownInSealed(descriptor, node, path)
            else -> emptyList()
        }
        else -> emptyList()
    }
}

private fun unknownInClass(descriptor: SerialDescriptor, node: HoconObject, path: String): List<UnknownKey> {
    val declared = (0 until descriptor.elementsCount).associateBy(descriptor::getElementName)
    return node.entries.flatMap { (key, value) ->
        val index = declared[key]
        if (index == null) {
            listOf(UnknownKey(join(path, key), value.asWritten(), dropped = false))
        } else {
            findUnknownKeys(descriptor.getElementDescriptor(index), value, join(path, key))
        }
    }
}

/** A sealed class is written as `type` plus `value`, where `type` picks the subclass describing `value`. */
private fun unknownInSealed(descriptor: SerialDescriptor, node: HoconObject, path: String): List<UnknownKey> {
    val type = (node.entries["type"] as? HoconScalar)?.text.orEmpty()
    val subclasses = descriptor.getElementDescriptor(1)
    return node.entries.flatMap { (key, value) ->
        when (key) {
            "type" -> emptyList()
            "value" -> findUnknownKeys(
                subclasses.getElementDescriptor(subclasses.getElementIndex(type)),
                value,
                join(path, key),
            )
            else -> listOf(UnknownKey(join(path, key), value.asWritten(), dropped = false))
        }
    }
}

private fun join(path: String, key: String) = if (path.isEmpty()) key else "$path.$key"

/** Scalars keep their raw text; objects and lists become one line of at most [MAX_RENDERED] characters. */
private fun HoconValue.asWritten(): String {
    if (this is HoconScalar) return text
    val rendered = inline()
    return if (rendered.length <= MAX_RENDERED) rendered else rendered.take(MAX_RENDERED - ELLIPSIS.length) + ELLIPSIS
}

private fun HoconValue.inline(): String = when (this) {
    is HoconScalar -> if (quoted) "\"$text\"" else text
    is HoconNull -> "null"
    is HoconList -> if (items.isEmpty()) "[]" else items.joinToString(prefix = "[", postfix = "]") { it.inline() }
    is HoconObject ->
        if (entries.isEmpty()) {
            "{}"
        } else {
            entries.entries.joinToString(prefix = "{ ", postfix = " }") { (key, value) -> "$key = ${value.inline()}" }
        }
}
