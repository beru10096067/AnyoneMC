<img src="docs/icon.svg" width="96" align="left" alt="">

# AnyoneMC

**Your own Minecraft server, for anyone.**<br>
Run a Minecraft: Java Edition server on a single Android phone. No PC, no root, no Termux.

<br clear="left">

> NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.

**English** | [日本語](README.md)

- Servers: Vanilla, Paper, Purpur, Folia, Gale, Fabric, Forge (1.17.1+), NeoForge (1.20.1+)
- Built-in frp client for playing over the internet (bring your own frps relay server)
- Console, files, plugins and mods, datapacks, backups, player management
- Requires Android 8.0+ on `arm64-v8a`

## Build

JDK 21 and the Android SDK (platform 34, build-tools 34.0.0):

```bash
./gradlew testDebugUnitTest assembleRelease
```

## License

[GNU AGPL v3.0](LICENSE). An unofficial modified version of [TinyMCServer](https://github.com/TinyMCServer/TinyMCServer) v1.4.9 (starclimber and contributors), changed since 2026-12-22. [Changes](CHANGELOG.md) · [Bundled components](NOTICE)
