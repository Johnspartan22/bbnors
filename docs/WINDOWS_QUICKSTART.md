# bbnors Windows Setup — Quick Start

Get the bbnors adapter running inside RuneLite on Windows. This guide assumes you're starting from scratch.

---

## What you need first

1. **JDK 21** — Download the Windows x64 **.msi installer** from https://adoptium.net/. During install, **check "Set JAVA_HOME variable"**.

2. **Git** — Download from https://git-scm.com/download/win. Use default settings.

3. **An OSRS account** — Create one at https://oldschool.runescape.com/ if you don't have one.

4. **IntelliJ IDEA** (optional but recommended) — Free Community edition from https://www.jetbrains.com/idea/download/

After installing JDK and Git, **open a new PowerShell window** and make sure they work:

```powershell
java -version      # should say 21.something
git --version      # should say git version 2.something
```

> **If `java -version` says "not recognized":** JAVA_HOME wasn't set during install. Run these two commands (fix the path if your JDK installed somewhere else):
> ```powershell
> [System.Environment]::SetEnvironmentVariable("JAVA_HOME", "C:\Program Files\Eclipse Adoptium\jdk-21.0.4.7-hotspot", "User")
> [System.Environment]::SetEnvironmentVariable("Path", "$env:Path;$env:JAVA_HOME\bin", "User")
> ```
> Then **close and reopen PowerShell** and try again.

---

## Step 1 — Clone and build bbnors

Pick a folder for your projects (your home folder works fine) and run:

```powershell
cd ~
git clone https://github.com/Johnspartan22/bbnors.git
cd bbnors
.\gradlew.bat :bbnors-core:jar :bbnors-motion:jar :bbnors-engine:jar :bbnors-api:jar
```

This builds the four library JARs that the RuneLite adapter needs. The first time takes a few minutes because Gradle downloads dependencies.

**Check it worked:** You should see JAR files in each module's `build/libs/` folder:

```powershell
dir bbnors-core\build\libs\       # bbnors-core-0.1.0-SNAPSHOT.jar
dir bbnors-api\build\libs\        # bbnors-api-0.1.0-SNAPSHOT.jar
```

---

## Step 2 — Clone the RuneLite plugin template

Go back to the same parent folder and clone RuneLite's official example-plugin:

```powershell
cd ~
git clone https://github.com/runelite/example-plugin.git bbnors-rl-plugin
cd bbnors-rl-plugin
```

Your folder structure now looks like:
```
C:\Users\YourName\
  bbnors\              ← the framework you just built
  bbnors-rl-plugin\    ← the RuneLite project (you're here now)
```

---

## Step 3 — Replace the build file

Open the build file in Notepad:

```powershell
notepad build.gradle.kts
```

**Delete everything** in the file and paste this instead:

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
val bbnorsDir = "../bbnors"   // ← change this if bbnors is in a different folder

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

dependencies {
    compileOnly("net.runelite:client:$runeLiteVersion")
    compileOnly("org.projectlombok:lombok:1.18.30")
    annotationProcessor("org.projectlombok:lombok:1.18.30")

    implementation(files(
        "$bbnorsDir/bbnors-core/build/libs/bbnors-core-0.1.0-SNAPSHOT.jar",
        "$bbnorsDir/bbnors-motion/build/libs/bbnors-motion-0.1.0-SNAPSHOT.jar",
        "$bbnorsDir/bbnors-engine/build/libs/bbnors-engine-0.1.0-SNAPSHOT.jar",
        "$bbnorsDir/bbnors-api/build/libs/bbnors-api-0.1.0-SNAPSHOT.jar"
    ))

    testImplementation("junit:junit:4.13.2")
    testImplementation("net.runelite:client:$runeLiteVersion")
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(21)
}

tasks.register<JavaExec>("run") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("org.bbnors.runelite.BbnorsPluginTest")
    jvmArgs = listOf(
        "-ea",
        "--add-opens=java.base/java.lang=ALL-UNNAMED"
    )
}
```

Save and close Notepad.

> **Important:** The `bbnorsDir` line assumes both folders are side by side (e.g. both under `C:\Users\YourName\`). If you put them somewhere else, change that path. Use forward slashes `/` even on Windows.

---

## Step 4 — Copy the adapter code

Delete the example plugin source files and replace them with the bbnors adapter:

```powershell
Remove-Item -Recurse -Force src\main\java\*
New-Item -ItemType Directory -Path src\main\java\org\bbnors\runelite -Force
Copy-Item ..\bbnors\bbnors-runelite\src\main\java\org\bbnors\runelite\*.java `
    src\main\java\org\bbnors\runelite\
```

**Check it worked:** You should see 13 `.java` files:

```powershell
dir src\main\java\org\bbnors\runelite\
```

---

## Step 5 — Create the launcher

RuneLite won't load your plugin unless you tell it to. Create a small launcher class that does this.

```powershell
New-Item -ItemType Directory -Path src\test\java\org\bbnors\runelite -Force
```

Now create the file `src\test\java\org\bbnors\runelite\BbnorsPluginTest.java`. You can do this in Notepad:

```powershell
notepad src\test\java\org\bbnors\runelite\BbnorsPluginTest.java
```

Paste this in and save:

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

**What this does:** It tells RuneLite "load the bbnors plugin as if it's a built-in plugin" before starting up. Without this, RuneLite would only load its own plugins and bbnors would never appear.

---

## Step 6 — Build

```powershell
.\gradlew.bat build
```

This compiles everything. If you see deprecation **warnings** about `InventoryID`, that's fine — ignore them. If you see **errors**, check the troubleshooting section below.

---

## Step 7 — Run it

```powershell
.\gradlew.bat run
```

This launches RuneLite. You'll see:
1. RuneLite's splash screen loading
2. The RuneLite client window
3. The login screen

**Enable the plugin:** Click the **wrench icon** (top right of RuneLite) → scroll down to **"bbnors"** → toggle it on.

> **Windows Defender popup:** If Windows asks to allow Java network access, click **Allow**. RuneLite needs to connect to OSRS servers.

---

## Step 8 — Log in and test

1. Log into your OSRS account
2. Look at the **PowerShell window** where you ran the command
3. You'll see diagnostic output showing live game state:

```
========== bbnors adapter diagnostic ==========

--- Session ---
  loggedIn() = true
  tick()     = 4283

--- Local player ---
  name()      = YourName
  tile()      = (3222, 3218)

--- NPCs ---
  count = 12
  [2692] Chicken at (3231, 3215) actions=[Attack, Examine]
```

4. Walk around, open your bank, right-click things — the diagnostic output updates in real time

---

## Running a script

Once the adapter is working:

1. In RuneLite, click the **wrench icon** → find **bbnors** in the plugin list
2. Expand the **Script** section in the bbnors config panel
3. Type a **Script ID** — the available scripts are printed in the console when the plugin starts. The examples are:
   - `chickens` — attacks nearby chickens
   - `woodcutter` — chops nearby trees
4. Toggle **Run Script** on to start, off to stop

---

## Troubleshooting

| Problem | Fix |
|---|---|
| `gradlew.bat` says "not recognized" | Make sure you're in the `bbnors-rl-plugin` folder |
| "Could not determine java version" | JAVA_HOME isn't set to JDK 21 — see the top of this guide |
| "JAVA_HOME does not point to the JDK" | Set JAVA_HOME to the JDK root folder, not the `bin` subfolder |
| RuneLite opens but crashes on login | The `--add-opens` JVM arg is missing — redo step 3 |
| Plugin doesn't appear in the wrench menu | Make sure `BbnorsPluginTest.java` exists in `src\test\java` — redo step 5 |
| "No suitable client found" | Try `.\gradlew.bat --refresh-dependencies run` |
| Diagnostic shows all FAILs | You're not logged in yet — log in first |
| `ClassNotFoundException` for bbnors classes | The JAR paths in `build.gradle.kts` are wrong — check step 3 |
| IntelliJ shows red underlines everywhere | **File → Invalidate Caches → Invalidate and Restart** |
| Build downloads take forever | Normal for the first build — it downloads RuneLite + all dependencies |

---

## Using IntelliJ (recommended)

IntelliJ makes it much easier to explore the RuneLite API and develop scripts.

1. Open IntelliJ → **File → Open** → select the `bbnors-rl-plugin` folder
2. Wait for it to import the Gradle project (progress bar at the bottom)
3. **Run → Edit Configurations → + → Gradle** → type `run` in the task field → Apply
4. Click the green **Run** button to launch RuneLite

IntelliJ's killer feature: **Ctrl+click** on any RuneLite type to see its source code and methods.

---

## Updating after code changes

When you make changes to the bbnors framework or adapter:

```powershell
# 1. Rebuild the bbnors JARs (from the bbnors folder)
cd ~\bbnors
.\gradlew.bat :bbnors-core:jar :bbnors-motion:jar :bbnors-engine:jar :bbnors-api:jar

# 2. Re-copy adapter files (from the plugin folder)
cd ~\bbnors-rl-plugin
Copy-Item ..\bbnors\bbnors-runelite\src\main\java\org\bbnors\runelite\*.java `
    src\main\java\org\bbnors\runelite\

# 3. Rebuild and run
.\gradlew.bat run
```
