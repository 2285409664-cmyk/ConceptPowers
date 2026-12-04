# Third-party notices

Concept Powers source code is distributed under the [MIT License](LICENSE). The following components retain their upstream licenses.

## Build tools

- **NeoForge MDK.** The 1.21.1 build uses the NeoForged project’s ModDevGradle template. Its MIT license and copyright notice are preserved in [the template license](mod-1.21.1/TEMPLATE_LICENSE.txt). [Upstream template](https://github.com/NeoForgeMDKs/MDK-1.21.1-ModDevGradle)
- **Gradle Wrapper.** The `gradlew` and `gradlew.bat` scripts and the wrapper JAR in `mod-1.21.1/` are distributed under Apache License 2.0. The scripts contain upstream notices and the wrapper JAR contains the license text at `META-INF/LICENSE`. The wrapper downloads the Gradle distribution for building the mod. [Gradle license](https://github.com/gradle/gradle/blob/v9.2.1/LICENSE)

## Bundled runtime library

The Minecraft 1.20.1 build embeds **MixinExtras for Forge 0.5.0** in `META-INF/jarjar/`. The nested JAR retains `LICENSE_MixinExtras`, including its MIT license and upstream copyright notice. The 1.21.1 and 26.3 builds obtain MixinExtras through NeoForge. [MixinExtras license](https://github.com/LlamaLad7/MixinExtras/blob/0.5.0/LICENSE)

## Artwork and game resources

The three inventory sprites for the Netherite Arrow, Cross Rocket and Memory Bottle were created for Concept Powers from earlier project artwork using image generation and pixel-art editing. The bow and crossbow models inherit Minecraft models by resource ID. Seven small Concept Powers textures supply the netherite ammunition overlays. Minecraft supplies the base weapon artwork at runtime.

Minecraft and its game assets remain subject to the terms of Mojang and Microsoft. Optional mod support, including Cataclysm weapon compatibility, detects items and behavior from the player’s installed mods. Those projects retain their own licenses. [Minecraft EULA](https://www.minecraft.net/en-us/eula)
