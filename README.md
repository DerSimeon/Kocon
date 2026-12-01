# Kocon

[![Maven Central](https://img.shields.io/maven-central/v/lol.simeon/kocon.svg?label=Maven%20Central)](https://central.sonatype.com/artifact/lol.simeon/kocon)
[![License](https://img.shields.io/badge/license-BSD--3--Clause-blue.svg)](LICENSE)

HOCON config files for Kotlin, backed by `@Serializable` data classes.

```kotlin
implementation("lol.simeon:kocon:0.2.1")
```

You also need the `kotlin("plugin.serialization")` Gradle plugin.

## Usage

```kotlin
@Serializable
data class ServerConfig(
    @Comment("Port the server listens on")
    val port: Int = 25565,
    val motd: String = "Hello",
)

val config: ServerConfig by useConfig { path = Path.of("config.conf") }
```

If the file doesn't exist, it's created from the defaults:

```hocon
# Port the server listens on
port = 25565
motd = "Hello"
```

Need to reload or save? Keep the handle:

```kotlin
val handle = useConfig<ServerConfig> {
    path = Path.of("config.conf")
    commentStyle = CommentStyle.DoubleSlash // default: Hashtag
    withDefault = false                     // default: true
    backup = false                          // default: true
    onUnknownKey = { logger.warning("${it.path} = ${it.value}") } // default: System.Logger "kocon"
}

handle.value = handle.value.copy(port = 25566)
handle.save()
handle.reload()
```

`Kocon.encodeToString(value)` and `Kocon.decodeFromString<T>(text)` work without a file.

## How it behaves

- Keys added to your class later get written into existing files. The file is only rewritten when something is missing, so your own comments survive otherwise.
- Unknown keys are reported, and dropped on the next rewrite. See below.
- A file that fails to load is never touched. Errors are `KoconException` with the key path and line.
- A failing `reload()` throws and keeps the previous `value`.
- With `withDefault = false`, nothing is ever written for you and a missing file throws.

Reads a practical subset of HOCON: objects, lists, all string forms, dotted keys, `#` and `//` comments. No includes or `${}` substitutions.

## Unknown keys and backups

- A rewrite only keeps what your class declares. Before an existing file is replaced, by a merge or by `save()`, it is copied to `<file>.bak`. If the copy fails, you get a `KoconException` and the file stays as it was.
- `<file>.bak` is the previous version, and the next rewrite replaces it. If the file about to be replaced has unknown keys or does not load, it is also kept as `<file>.dropped-1.bak`, `.dropped-2.bak` and so on. Kocon never overwrites or deletes those; remove them once you have looked.
- A write that would not change the file is skipped, backup included.
- `backup = false` turns both kinds of copy off.
- Keys your class doesn't declare go to `onUnknownKey` on every load, with their path (`items[2].name`) and value. Keys of `Map` properties are data and never count.
- `dropped` is true when the file is rewritten and the key is gone. Otherwise the key is still there, and `save()` reports it again with `dropped = true`.
- The default handler logs a `WARNING` to `System.getLogger("kocon")`. It includes the value, so pass your own handler if a misspelled key could hold a secret.

```kotlin
val handle = useConfig<ServerConfig> {
    path = Path.of("config.conf")
    onUnknownKey = { key ->
        val fate = if (key.dropped) "removed, see config.conf.dropped-*.bak" else "ignored"
        logger.warning("Unknown config key ${key.path} (${key.value}): $fate")
    }
}
```

## Building

JDK 25, Kotlin 2.4. `./gradlew build` runs detekt, the tests and an 80% coverage check.

## License

BSD 3-Clause.
