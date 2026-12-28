# ThereAreNoMoreServerResources

![Texture editor](images/cover.png)

A client-side Fabric mod for Minecraft 1.21.11. Edit any texture right inside the game, even textures from server resource packs.

[Download on Modrinth](https://modrinth.com/mod/therearenomoreserverresources)

## How to use

1. Press **Right Shift**.
2. Pick a texture.
3. Resize, rotate, recolor, mirror, hide or redraw it, or load your own PNG.
4. Click **Apply**.

Only you see the changes. Server files are never modified. Your edits are stored in `config/texmenu`.

![Drawing a texture](images/draw.png)

## Requirements

- Minecraft 1.21.11
- Fabric Loader 0.16.0 or newer
- [Fabric API](https://modrinth.com/mod/fabric-api)

## Build from source

You need JDK 25 to run the build.

```
gradlew.bat build
```

On Linux or macOS, run `sh gradlew build`. The jar appears in `build/libs`.

## Credits

Idea and publishing: bohdanminecraft. The code, icon and description were made with Claude (AI). The mod itself does not use AI.

## License

[MIT](LICENSE)
