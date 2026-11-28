# RuneLite adapter: Windows setup guide

From zero to running the bbnors adapter against the official OSRS client on Windows.

> **This is a learning experiment.** The adapter reads game state through RuneLite's
> public plugin API. It is for personal, educational use only.

## Prerequisites

### 1. Install JDK 21

Download the **Windows x64 .msi installer** from [Adoptium](https://adoptium.net/).
During install, check the option **"Set JAVA_HOME variable"** — this saves you a
manual step later.

After installing, open a **new** PowerShell window and verify:

```powershell
java -version     # should show 21.x
javac -version    # should show 21.x
```

If it still shows an old version or "not recognized," JAVA_HOME wasn't set.
Fix it manually:

```powershell
# Find where JDK 21 installed (usually here):
dir "C:\Program Files\Eclipse Adoptium\"

# Set it permanently (replace with your actual path):
[System.Environment]::SetEnvironmentVariable("JAVA_HOME", "C:\Program Files\Eclipse Adoptium\jdk-21.0.4.7-hotspot", "User")

# Add to PATH:
[System.Environment]::SetEnvironmentVariable("Path", "$env:Path;$env:JAVA_HOME\bin", "User")

# Close and reopen PowerShell, then verify again
```

### 2. Install Git

Download from [git-scm.com](https://git-scm.com/download/win). Use the default
settings in the installer. Verify:

```powershell
git --version
```

### 3. OSRS account

You need an Old School RuneScape account to log in.
Create one at [oldschool.runescape.com](https://oldschool.runescape.com/) if you
don't have one.

### 4. IntelliJ IDEA (recommended)

Download the free Community edition from
[jetbrains.com](https://www.jetbrains.com/idea/download/#section=windows).
RuneLite plugin development is much easier with IntelliJ's code completion and
navigation.

---

## Step 1: Clone and build bbnors

Open PowerShell and navigate to where you want the projects (e.g. your home folder
or a `Projects` folder):

```powershell
cd ~
git clone https://github.com/Johnspartan22/bbnors.git
cd bbnors
.\gradlew.bat :bbnors-core:jar :bbnors-motion:jar :bbnors-engine:jar :bbnors-api:jar
```

This builds the four JARs the adapter depends on. Verify they exist:

```powershell
dir bbnors-core\build\libs\       # bbnors-core-0.1.0-SNAPSHOT.jar
dir bbnors-motion\build\libs\     # bbnors-motion-0.1.0-SNAPSHOT.jar
dir bbnors-engine\build\libs\     # bbnors-engine-0.1.0-SNAPSHOT.jar
dir bbnors-api\build\libs\        # bbnors-api-0.1.0-SNAPSHOT.jar
```

If any JAR is missing, check the build output for errors. The most common issue
is JAVA_HOME not pointing to JDK 21.

## Step 2: Clone the RuneLite example plugin

This is RuneLite's official plugin template. It has a Gradle build pre-configured
with RuneLite as a dependency and a `run` task that launches RuneLite with your plugin.

```powershell
cd ~
git clone https://github.com/runelite/example-plugin.git bbnors-rl-plugin
cd bbnors-rl-plugin
```

## Step 3: Configure the build

Open `build.gradle.kts` in Notepad (or IntelliJ) and **replace its entire contents** with:

```powershell
# Open in Notepad:
notepad build.gradle.kts
```

Paste this in (delete everything that was there first):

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

val runeLiteVersion = "latest.release"   // ← auto-resolves to newest stable RuneLite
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
    // RuneLite client on test classpath so the test launcher can start it
    testImplementation("net.runelite:client:$runeLiteVersion")
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(21)
}

// Launch RuneLite with the bbnors plugin loaded via ExternalPluginManager.
// The launcher class lives in src/test/java (see step 4b).
tasks.register<JavaExec>("run") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("org.bbnors.runelite.BbnorsPluginTest")
    jvmArgs = listOf(
        "-ea",                                    // enable assertions
        "--add-opens=java.base/java.lang=ALL-UNNAMED"  // RuneLite needs this on JDK 17+
    )
}
```

Save and close Notepad.

> **Important:** The `bbnorsDir` path assumes both `bbnors` and `bbnors-rl-plugin`
> are in the same parent folder (e.g. both under `C:\Users\YourName\`). If you put
> them somewhere else, update that path. Use forward slashes `/` even on Windows —
> Gradle handles them fine.

## Step 4: Copy the adapter source code

Delete the example plugin's source and copy in the bbnors adapter:

```powershell
Remove-Item -Recurse -Force src\main\java\*
New-Item -ItemType Directory -Path src\main\java\org\bbnors\runelite -Force
Copy-Item ..\bbnors\bbnors-runelite\src\main\java\org\bbnors\runelite\*.java `
    src\main\java\org\bbnors\runelite\
```

### Step 4b: Create the test launcher

RuneLite only auto-loads its own hub plugins. To load an external plugin during
development, you need a small launcher class that calls `ExternalPluginManager.loadBuiltin()`.
This is the same pattern RuneLite's own example-plugin template uses.

```powershell
New-Item -ItemType Directory -Path src\test\java\org\bbnors\runelite -Force
```

Create `src\test\java\org\bbnors\runelite\BbnorsPluginTest.java` with this content:

```java
package org.bbnors.runelite;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class BbnorsPluginTest {
    public static void main(String[] args) throws Exception {
        ExternalPluginManager.loadBuiltin(BbnorsPlugin.class);
        RuneLite.main(args);
    }
}
```

This tells RuneLite to load `BbnorsPlugin` as a built-in external plugin before
starting, so it appears in the plugin list without needing to be published to
the plugin hub.

Verify you have all 13 adapter files plus the test launcher:

```powershell
dir src\main\java\org\bbnors\runelite\
```

You should see:
```
AdapterDiagnostic.java
BbnorsConfig.java
BbnorsPlugin.java
RuneLiteActor.java
RuneLiteCameraModel.java
RuneLiteCollisionMap.java
RuneLiteGameClient.java
RuneLiteGameObject.java
RuneLiteGroundItem.java
RuneLiteInterfaceLayout.java
RuneLiteMenuModel.java
RuneLiteNpc.java
RuneLitePlayer.java
```

## Step 5: Build

```powershell
.\gradlew.bat build
```

This should compile cleanly. The adapter already targets the current RuneLite API
(WorldView for entities/scene, ComponentID for widgets, etc.).

If you see deprecation **warnings** about `InventoryID`, those are expected — the
enum still works but will eventually be replaced by raw int container IDs.

If you hit **compile errors** after updating `runeliteVersion` in `build.gradle`,
the RuneLite API likely changed. Common things to check:

- Browse the RuneLite API javadoc at https://static.runelite.net/runelite-api/apidocs/
- In IntelliJ: **Ctrl+click** into a RuneLite type to see its current methods
- In IntelliJ: **Ctrl+Shift+F** to search across RuneLite's source JARs

## Step 6: Run it

Once it compiles cleanly:

```powershell
.\gradlew.bat run
```

This launches RuneLite. You'll see:
1. RuneLite's splash screen
2. The RuneLite client window
3. The login screen

**Enable the plugin:** Click the wrench icon (top right) → scroll to "bbnors" →
toggle it on. (It may auto-enable since it's a local plugin.)

> **Windows Defender / firewall:** You may get a Windows popup asking to allow Java
> network access. Click **Allow** — RuneLite needs to connect to the OSRS servers.

## Step 7: Log in and test

1. Log into your OSRS account
2. Watch the **PowerShell window** where you ran `.\gradlew.bat run`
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
| `gradlew.bat` says "not recognized" | Make sure you're in the `bbnors-rl-plugin` folder |
| "Could not determine java version" | JAVA_HOME isn't set to JDK 21 — see Prerequisites |
| "JAVA_HOME does not point to the JDK" | Set JAVA_HOME to the JDK root (not the `bin` subfolder) |
| RuneLite opens but crashes on login | The `--add-opens` JVM arg is missing — check step 3 |
| Plugin doesn't appear in the list | Check that `@PluginDescriptor` annotation is on `BbnorsPlugin` |
| "No suitable client found" on run | Maven cache may be stale; try `.\gradlew.bat --refresh-dependencies run` |
| Diagnostic shows all FAILs | You're probably not logged in yet — log in first |
| Diagnostic shows some WARNs | Expected for things like "no ground items nearby" |
| `ClassNotFoundException` for bbnors classes | The JAR paths in `build.gradle.kts` are wrong — check step 3 |
| Windows Defender blocks the app | Allow Java through the firewall when prompted |
| Build downloads take forever | First build downloads RuneLite + all dependencies; subsequent builds are fast |

## Project structure after setup

```
C:\Users\YourName\
  bbnors\                        ← the framework (this repo)
    bbnors-core\
    bbnors-motion\
    bbnors-engine\
    bbnors-api\
    bbnors-runelite\             ← adapter source (canonical copy)
    bbnors-lab\
    bbnors-examples\

  bbnors-rl-plugin\              ← RuneLite plugin project (runs the adapter)
    build.gradle.kts             ← configured in step 3
    src\main\java\org\bbnors\runelite\   ← copied from bbnors-runelite
    src\test\java\org\bbnors\runelite\BbnorsPluginTest.java  ← launcher
```

The `bbnors-runelite` module in the main repo is the canonical source. The
`bbnors-rl-plugin` project is the RuneLite-specific build that actually runs it.
When you change adapter code, edit in `bbnors-runelite` and copy to the plugin project.

## Using IntelliJ IDEA (recommended)

1. Open IntelliJ → **File → Open** → select the `bbnors-rl-plugin` folder
2. IntelliJ will detect the Gradle project and import it
3. Wait for indexing and dependency download to complete (progress bar at the bottom)
4. The RuneLite API will be available for code completion and navigation
5. **Run → Edit Configurations → + → Gradle** → task: `run` → Apply
6. Click the green **Run** button to launch RuneLite with the plugin

IntelliJ's advantage: you can **Ctrl+click** into any RuneLite type to see exactly
what methods exist. This is essential for exploring the API as you extend the adapter.

> **Tip:** If IntelliJ shows red underlines everywhere, go to
> **File → Invalidate Caches → Invalidate and Restart**. It sometimes needs a nudge
> after a big `build.gradle.kts` change.
