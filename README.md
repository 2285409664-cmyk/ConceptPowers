# Concept Powers · 概念能力

This mod was created by ChatGPT. 本模组由 ChatGPT 制作。

A Minecraft Java Edition RPG mod for co-op survival, dungeons and PvP. Each player chooses one ability. Experience earned during play unlocks five power tiers.

- **Explosion** arms blocks, creatures and projectiles for immediate or delayed detonation. A Netherite Arrow can be detonated up to ten times.
- **Momentum** lets you dash, push creatures and accelerate projectiles. Hold a fully drawn bow longer to drive the shot deeper into terrain.
- **Restoration** records health, hunger or position for later rewind. A Memory Bottle can keep a record when you switch categories.

Install the matching mod JAR on both the client and the server. Hold **V** to select a mode, tap **V** to prepare a contact or record, and press **R** to activate it.  The interface supports English and Simplified Chinese.

**概念能力**是面向合作生存、副本和 PvP 的 Minecraft Java 版 RPG 模组。每名玩家选择一种能力，冒险中获得的经验累计解锁五个档位。爆破能引爆方块、生物和投射物，动量能让玩家冲刺、把生物推向墙面，或让箭穿过地形，复原则能记录生命、饥饿或位置，随后回到记录的状态。

客户端和服务端都要安装与游戏版本对应的 JAR。长按 **V** 选择模式，短按 **V** 准备附能或保存记录，按 **R** 施放。

## Build · 构建

This source tree is based on version **0.3.1**. Run the following commands from the **repository root**. Use `mod-1.21.1\gradlew.bat` on Windows. The first build downloads the development dependencies. Each JAR is written to the selected project's `build/libs/` directory.

从仓库根目录运行对应的命令。三个版本共用仓库内的 Gradle Wrapper 和 `common/`，并分别生成可安装的 JAR。

- **1.20.1 · Forge / NeoForge** — JDK 17 for the mod and JDK 21 for development dependencies. Run `./mod-1.21.1/gradlew -p mod-1.20.1 build`.
- **1.21.1 · NeoForge** — JDK 21. Run `./mod-1.21.1/gradlew -p mod-1.21.1 build`.
- **26.3 · NeoForge** — JDK 25. Run `./mod-1.21.1/gradlew -p mod-26.3 build`.

## Game tests · 游戏内回归测试

Each project includes server-side tests for ability rules and interactions. Use the command for the version you are changing.

```sh
./mod-1.21.1/gradlew -p mod-1.20.1 -PlegacyGameTests runGameTestServer
./mod-1.21.1/gradlew -p mod-1.21.1 -I gradle/volley-gametest.init.gradle runGameTestServer
./mod-1.21.1/gradlew -p mod-26.3 -PportGameTests runGameTestServer
```

## License · 许可

Concept Powers is available under the MIT License. Third-party components retain their own licenses. 本项目的原创部分使用 MIT 许可证，第三方组件沿用各自的许可。[MIT License](LICENSE) · [Third-party notices](THIRD_PARTY_NOTICES.md)
