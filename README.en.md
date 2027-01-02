<img src="docs/icon.svg" width="96" align="left" alt="">

# AnyoneMC

**Your own Minecraft server, for anyone.**<br>
Run a Minecraft: Java Edition server on a single Android phone. No PC, no root, no Termux.

<br clear="left">

> NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.

**English** | [日本語](README.md)

- Servers: Vanilla, Paper, Purpur, Folia, Gale, Fabric, Forge (1.6.1+), NeoForge (1.20.1+)
- Minecraft versions: Vanilla 1.2.5 and later, including 1.7.10, 1.8.9, 1.12.2 and 1.16.5
- Invite friends through playit.gg after signing in once
- Automatic performance work with no mods to install: lighter mob, collision, hopper and spawning logic on Vanilla, Fabric, Forge and NeoForge 1.14.4 to 26.4.1, and part of it on Paper and Purpur 1.17 to 26.4.1
- Console, files, plugins and mods, datapacks, backups, player management
- Requires Android 8.0+ on `arm64-v8a`

## Build

JDK 21 and the Android SDK (platform 34, build-tools 34.0.0):

```bash
./gradlew testDebugUnitTest assembleRelease
```

## License

[GNU AGPL v3.0](LICENSE). An unofficial modified version of [TinyMCServer](https://github.com/TinyMCServer/TinyMCServer) v1.4.9 (starclimber and contributors), changed since 2026-12-22. [Changes](CHANGELOG.md) · [Bundled components](NOTICE)
