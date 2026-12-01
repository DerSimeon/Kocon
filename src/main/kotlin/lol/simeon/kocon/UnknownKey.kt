package lol.simeon.kocon

/**
 * A key found in a config file that the target class does not declare.
 *
 * @property path dotted key path, with list positions, such as `items[2].name`.
 * @property value the scalar text as written, or a shortened rendering of an object or list.
 * @property dropped true when the file is rewritten now, which removes the key.
 */
data class UnknownKey(val path: String, val value: String, val dropped: Boolean)
