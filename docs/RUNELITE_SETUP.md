# RuneLite adapter: complete setup guide

From zero to running the bbnors adapter against the official OSRS client.

> **This is a learning experiment.** The adapter reads game state through RuneLite's
> public plugin API. It is for personal, educational use only.

## Prerequisites

| What | Why | Install |
|---|---|---|
| **JDK 21** | bbnors requires Java 21 (records, etc.) | [Adoptium](https://adoptium.net/) or `brew install openjdk@21` / `sdkman install java 21-tem` |
| **Git** | clone repos | [git-scm.com](https://git-scm.com/) |
| **An OSRS account** | log in to the game | [oldschool.runescape.com](https://oldschool.runescape.com/) |
| **IntelliJ IDEA** (recommended) | RuneLite plugin dev is easiest here | [jetbrains.com](https://www.jetbrains.com/idea/download/) (Community edition is fine) |

Verify JDK 21:
```bash
java -version    # should show 21.x
javac -version   # should show 21.x
```

## Step 1: Clone and build bbnors

```bash
git clone https://github.com/Johnspartan22/bbnors.git
cd bbnors
./gradlew :bbnors-core:jar :bbnors-motion:jar :bbnors-engine:jar :bbnors-api:jar
```

This builds the four JARs the adapter depends on. They'll be in each module's
`build/libs/` directory. Note the full paths — you'll need them in step 3:

```bash
ls bbnors-core/build/libs/       # bbnors-core-0.1.0-SNAPSHOT.jar
ls bbnors-motion/build/libs/     # bbnors-motion-0.1.0-SNAPSHOT.jar
ls bbnors-engine/build/libs/     # bbnors-engine-0.1.0-SNAPSHOT.jar
ls bbnors-api/build/libs/        # bbnors-api-0.1.0-SNAPSHOT.jar
```

## Step 2: Clone the RuneLite example plugin

This is RuneLite's official plugin template. It has a Gradle build pre-configured
with RuneLite as a dependency and a `run` task that launches RuneLite with your plugin.

```bash
cd ..
git clone https://github.com/runelite/example-plugin.git bbnors-rl-plugin
cd bbnors-rl-plugin
```

## Step 3: Configure the build

Replace the contents of `build.gradle.kts` with:

```kotlin
plugins {
    java
}

repositories {
    mavenLocal()
    maven {
        url = uri("https://repo.runelite.net")
    }
    mavenCentral()
}

val runeLiteVersion = "latest.release"
val bbnorsDir = "../bbnors"   // ← adjust if your bbnors checkout is elsewhere

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

dependencies {
    // RuneLite (provided at runtime by the client)
    compileOnly("net.runelite:client:$runeLiteVersion")

    // Lombok (RuneLite uses it internally)
    compileOnly("org.projectlombok:lombok:1.18.30")
    annotationProcessor("org.projectlombok:lombok:1.18.30")

    // bbnors modules (compiled JARs from step 1)
    implementation(files(
        "$bbnorsDir/bbnors-core/build/libs/bbnors-core-0.1.0-SNAPSHOT.jar",
        "$bbnorsDir/bbnors-motion/build/libs/bbnors-motion-0.1.0-SNAPSHOT.jar",
        "$bbnorsDir/bbnors-engine/build/libs/bbnors-engine-0.1.0-SNAPSHOT.jar",
        "$bbnorsDir/bbnors-api/build/libs/bbnors-api-0.1.0-SNAPSHOT.jar"
    ))

    testImplementation("junit:junit:4.13.2")
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(21)
}

// This task launches RuneLite with your plugin loaded
tasks.register<JavaExec>("run") {
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("net.runelite.client.RuneLite")
    jvmArgs = listOf(
        "-ea",                                    // enable assertions
        "--add-opens=java.base/java.lang=ALL-UNNAMED"  // RuneLite needs this on JDK 17+
    )
}
```

## Step 4: Copy the adapter source code

Delete the example plugin's source and copy in the bbnors adapter:

**macOS / Linux:**
```bash
rm -rf src/main/java/*
mkdir -p src/main/java/org/bbnors/runelite
cp ../bbnors/bbnors-runelite/src/main/java/org/bbnors/runelite/*.java \
   src/main/java/org/bbnors/runelite/
```

**Windows (PowerShell):**
```powershell
Remove-Item -Recurse src\main\java\*
New-Item -ItemType Directory -Path src\main\java\org\bbnors\runelite -Force
Copy-Item ..\bbnors\bbnors-runelite\src\main\java\org\bbnors\runelite\*.java `
    src\main\java\org\bbnors\runelite\
```

Verify you have these files:
```
src/main/java/org/bbnors/runelite/
  AdapterDiagnostic.java
  BbnorsPlugin.java
  RuneLiteActor.java
  RuneLiteCollisionMap.java
  RuneLiteGameClient.java
  RuneLiteGameObject.java
  RuneLiteGroundItem.java
  RuneLiteInterfaceLayout.java
  RuneLiteMenuModel.java
  RuneLiteNpc.java
  RuneLitePlayer.java
```

## Step 5: First build (expect compile errors)

```bash
./gradlew build
```

**This will likely show compile errors.** That's expected and part of the learning.
The RuneLite API changes between versions, so some method names or signatures won't
match exactly. Common fixes:

| Error | Likely fix |
|---|---|
| `cannot find symbol: method getPlayerId()` | Change to `getId()` or check RuneLite's `Player` javadoc |
| `cannot find symbol: class TileItem` | May be `ItemLayer` or accessed differently; check `Tile` javadoc |
| `cannot find symbol: method getGroundItems()` | Tiles may use `getItemLayer()` → `getItems()` |
| `cannot find symbol: WidgetInfo.BANK_CONTAINER` | Widget IDs change; search RuneLite source for the bank widget |
| `cannot find symbol: method getTransformedComposition()` | May be `getComposition()` or `transform()` |
| `incompatible types` on Perspective methods | Parameter types may differ; check Perspective javadoc |

**How to find the right method names:** RuneLite publishes javadocs and the source
is on GitHub. When a method doesn't exist:

```bash
# Search the RuneLite API for the right method name:
# In IntelliJ: Ctrl+Shift+F → search the RuneLite dependency
# Or browse: https://github.com/runelite/runelite/tree/master/runelite-api/src/main/java/net/runelite/api
```

Fix each error, rebuild, repeat. This is where most of the learning happens — you'll
see exactly how RuneLite exposes game state.

## Step 6: Run it

Once it compiles:

```bash
./gradlew run
```

This launches RuneLite. You'll see:
1. RuneLite's splash screen
2. The RuneLite client window
3. The login screen

**Enable the plugin:** Click the wrench icon (top right) → scroll to "bbnors" →
toggle it on. (It may auto-enable since it's a local plugin.)

## Step 7: Log in and test

1. Log into your OSRS account
2. Watch the **console output** (the terminal where you ran `./gradlew run`)
3. Every ~6 seconds you'll see the diagnostic report:

```
========== bbnors adapter diagnostic ==========

--- Session ---
  loggedIn() = true
  tick()     = 4283
    OK: loggedIn
    OK: tick

--- Local player ---
  name()      = YourName
  tile()      = (3222, 3218)
  ...

--- NPCs ---
  count = 12
  [2692] Chicken at (3231, 3215) actions=[Attack, Examine]
  ...
```

4. Walk around, open your bank, right-click things — watch the diagnostic output
   change to reflect the live game state

## Step 8: What to try once it works

**Read-only tests (safe):**
- Walk to different areas and watch NPC/object lists change
- Open your bank and verify `bankOpen()` flips to true
- Equip/unequip items and check the equipment list
- Right-click something and see the menu entries
- Go to different floors (planes) and check collision data

**Understanding the adapter:**
- Read each adapter class — they're heavily commented with "Learning notes"
- Compare `RuneLiteGameClient` with `SimulatedGame` to see how the same interface
  is backed by completely different implementations
- Look at how `tileToScreen()` works differently (RuneLite uses 3D projection;
  the simulator uses a 2D rotation)

## Troubleshooting

| Problem | Fix |
|---|---|
| `./gradlew run` says "Could not determine java version" | Make sure `JAVA_HOME` points to JDK 21 |
| RuneLite opens but crashes on login | Add `--add-opens` JVM args (see step 3) |
| Plugin doesn't appear in the list | Check that `@PluginDescriptor` annotation is on `BbnorsPlugin` |
| "No suitable client found" on run | RuneLite `latest.release` may need Maven cache; try specifying a version like `1.10.44` |
| Diagnostic shows all FAILs | You're probably not logged in yet — log in first |
| Diagnostic shows some WARNs | Expected for things like "no ground items nearby" |
| `ClassNotFoundException` for bbnors classes | The JAR paths in `build.gradle.kts` are wrong; check step 3 |

## Project structure after setup

```
~/
  bbnors/                      ← the framework (this repo)
    bbnors-core/
    bbnors-motion/
    bbnors-engine/
    bbnors-api/
    bbnors-runelite/           ← adapter source (canonical copy)
    bbnors-lab/
    bbnors-examples/

  bbnors-rl-plugin/            ← RuneLite plugin project (runs the adapter)
    build.gradle.kts           ← configured in step 3
    src/main/java/org/bbnors/runelite/   ← copied from bbnors-runelite
```

The `bbnors-runelite` module in the main repo is the canonical source. The
`bbnors-rl-plugin` project is the RuneLite-specific build that actually runs it.
When you change adapter code, edit in `bbnors-runelite` and copy to the plugin project
(or symlink the source directory).

## Using IntelliJ IDEA (recommended)

1. Open IntelliJ → **File → Open** → select the `bbnors-rl-plugin` folder
2. IntelliJ will detect the Gradle project and import it
3. Wait for indexing and dependency download to complete
4. The RuneLite API will be available for code completion and navigation
5. **Run → Edit Configurations → + → Gradle** → task: `run` → Apply
6. Click the green Run button to launch RuneLite with the plugin

IntelliJ's advantage: when a RuneLite method name is wrong, you can Ctrl+click into
the RuneLite API source and see exactly what methods exist. This is the fastest way
to fix the compile errors from step 5.
