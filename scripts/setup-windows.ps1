#Requires -Version 5.1
<#
.SYNOPSIS
    bbnors Windows setup script — installs and configures everything automatically.

.DESCRIPTION
    Run this in PowerShell to set up bbnors + RuneLite adapter from scratch.
    Safe to re-run: skips steps that are already done, picks up where it left off.

.EXAMPLE
    # First time (from any folder):
    Set-ExecutionPolicy -Scope CurrentUser -ExecutionPolicy RemoteSigned -Force
    .\setup-windows.ps1

    # Re-run after a failure or update:
    .\setup-windows.ps1
#>

param(
    [string]$InstallDir = "$HOME",
    [string]$RuneLiteVersion = "1.10.44",
    [switch]$SkipRun
)

$ErrorActionPreference = "Stop"

# ── Helpers ──────────────────────────────────────────────────────────────────

function Write-Step  { param([string]$msg) Write-Host "`n=== $msg ===" -ForegroundColor Cyan }
function Write-Ok    { param([string]$msg) Write-Host "  [OK] $msg" -ForegroundColor Green }
function Write-Skip  { param([string]$msg) Write-Host "  [SKIP] $msg" -ForegroundColor Yellow }
function Write-Fail  { param([string]$msg) Write-Host "  [FAIL] $msg" -ForegroundColor Red }
function Write-Info  { param([string]$msg) Write-Host "  $msg" -ForegroundColor Gray }

function Test-Command {
    param([string]$cmd)
    try { Get-Command $cmd -ErrorAction Stop | Out-Null; return $true }
    catch { return $false }
}

function Invoke-Checked {
    param([string]$description, [scriptblock]$block)
    Write-Info "Running: $description"
    try {
        & $block
        if ($LASTEXITCODE -and $LASTEXITCODE -ne 0) {
            throw "Command exited with code $LASTEXITCODE"
        }
        return $true
    }
    catch {
        Write-Fail "$description"
        Write-Host "    Error: $_" -ForegroundColor Red
        return $false
    }
}

$script:stepsPassed = 0
$script:stepsSkipped = 0
$script:stepsFailed = 0

# ── Step 1: Check Java 21 ───────────────────────────────────────────────────

Write-Step "Step 1/9 — Checking Java 21"

$javaOk = $false
if (Test-Command "java") {
    $javaVer = & java -version 2>&1 | Select-Object -First 1
    if ($javaVer -match '"21\.' -or $javaVer -match ' 21\.') {
        Write-Ok "Java 21 found: $javaVer"
        $javaOk = $true
        $script:stepsSkipped++
    }
    else {
        Write-Fail "Java found but wrong version: $javaVer"
        Write-Info "Need Java 21. Download from: https://adoptium.net/"
        Write-Info "During install, CHECK 'Set JAVA_HOME variable'"
        Write-Info "After installing, CLOSE this PowerShell and re-run this script."
    }
}
else {
    Write-Fail "Java not found"
    Write-Info "Download JDK 21 from: https://adoptium.net/"
    Write-Info "Pick the Windows x64 .msi installer"
    Write-Info "During install, CHECK 'Set JAVA_HOME variable'"
    Write-Info "After installing, CLOSE this PowerShell and re-run this script."
}

if (-not $javaOk) {
    # Check if JDK 21 is installed but not on PATH
    $adoptiumPath = "C:\Program Files\Eclipse Adoptium"
    if (Test-Path $adoptiumPath) {
        $jdk21 = Get-ChildItem $adoptiumPath -Directory | Where-Object { $_.Name -match "jdk-21" } | Select-Object -First 1
        if ($jdk21) {
            Write-Info ""
            Write-Info "Found JDK 21 at $($jdk21.FullName) but it's not on your PATH."
            Write-Info "Fixing JAVA_HOME and PATH now..."
            [System.Environment]::SetEnvironmentVariable("JAVA_HOME", $jdk21.FullName, "User")
            $currentPath = [System.Environment]::GetEnvironmentVariable("Path", "User")
            if ($currentPath -notlike "*$($jdk21.FullName)\bin*") {
                [System.Environment]::SetEnvironmentVariable("Path", "$currentPath;$($jdk21.FullName)\bin", "User")
            }
            # Update current session
            $env:JAVA_HOME = $jdk21.FullName
            $env:Path = "$env:Path;$($jdk21.FullName)\bin"

            # Re-check
            $javaVer = & java -version 2>&1 | Select-Object -First 1
            if ($javaVer -match '"21\.' -or $javaVer -match ' 21\.') {
                Write-Ok "Fixed! Java 21 now available: $javaVer"
                $javaOk = $true
                $script:stepsPassed++
            }
        }
    }

    if (-not $javaOk) {
        $script:stepsFailed++
        Write-Host "`nCannot continue without Java 21. Install it and re-run this script." -ForegroundColor Red
        exit 1
    }
}

# Also check JAVA_HOME
if ($env:JAVA_HOME) {
    if (Test-Path "$env:JAVA_HOME\bin\java.exe") {
        Write-Ok "JAVA_HOME is set: $env:JAVA_HOME"
    }
    else {
        Write-Fail "JAVA_HOME is set to '$env:JAVA_HOME' but java.exe not found there"
        Write-Info "Fix: Set JAVA_HOME to the JDK root folder (not the bin subfolder)"
    }
}
else {
    Write-Info "JAVA_HOME not set (may cause Gradle issues). Trying to set it..."
    $adoptiumPath = "C:\Program Files\Eclipse Adoptium"
    if (Test-Path $adoptiumPath) {
        $jdk21 = Get-ChildItem $adoptiumPath -Directory | Where-Object { $_.Name -match "jdk-21" } | Select-Object -First 1
        if ($jdk21) {
            [System.Environment]::SetEnvironmentVariable("JAVA_HOME", $jdk21.FullName, "User")
            $env:JAVA_HOME = $jdk21.FullName
            Write-Ok "Set JAVA_HOME to $($jdk21.FullName)"
        }
    }
}

# ── Step 2: Check Git ────────────────────────────────────────────────────────

Write-Step "Step 2/9 — Checking Git"

if (Test-Command "git") {
    $gitVer = & git --version 2>&1
    Write-Ok "Git found: $gitVer"
    $script:stepsSkipped++
}
else {
    Write-Fail "Git not found"
    Write-Info "Download from: https://git-scm.com/download/win"
    Write-Info "Use default settings in the installer."
    Write-Info "After installing, CLOSE this PowerShell and re-run this script."
    $script:stepsFailed++
    Write-Host "`nCannot continue without Git. Install it and re-run this script." -ForegroundColor Red
    exit 1
}

# ── Step 3: Clone bbnors ─────────────────────────────────────────────────────

Write-Step "Step 3/9 — Getting bbnors source code"

$bbnorsDir = Join-Path $InstallDir "bbnors"

if (Test-Path (Join-Path $bbnorsDir ".git")) {
    Write-Skip "bbnors already cloned at $bbnorsDir"
    # Pull latest changes
    Write-Info "Pulling latest changes..."
    Push-Location $bbnorsDir
    $pulled = Invoke-Checked "git pull" { git pull --ff-only 2>&1 | Out-Host }
    Pop-Location
    if (-not $pulled) {
        Write-Info "Pull failed (maybe you have local changes). Continuing with existing code."
    }
    $script:stepsSkipped++
}
else {
    $cloned = Invoke-Checked "git clone bbnors" {
        git clone "https://github.com/Johnspartan22/bbnors.git" $bbnorsDir 2>&1 | Out-Host
    }
    if (-not $cloned) {
        $script:stepsFailed++
        Write-Host "`nFailed to clone bbnors. Check your internet connection and try again." -ForegroundColor Red
        exit 1
    }
    Write-Ok "Cloned bbnors to $bbnorsDir"
    $script:stepsPassed++
}

# ── Step 4: Build bbnors JARs ────────────────────────────────────────────────

Write-Step "Step 4/9 — Building bbnors JARs"

$requiredJars = @(
    "bbnors-core\build\libs\bbnors-core-0.1.0-SNAPSHOT.jar",
    "bbnors-motion\build\libs\bbnors-motion-0.1.0-SNAPSHOT.jar",
    "bbnors-engine\build\libs\bbnors-engine-0.1.0-SNAPSHOT.jar",
    "bbnors-api\build\libs\bbnors-api-0.1.0-SNAPSHOT.jar"
)

$allJarsExist = $true
foreach ($jar in $requiredJars) {
    $jarPath = Join-Path $bbnorsDir $jar
    if (-not (Test-Path $jarPath)) {
        $allJarsExist = $false
        break
    }
}

if ($allJarsExist) {
    Write-Skip "All 4 bbnors JARs already built"
    foreach ($jar in $requiredJars) {
        $name = Split-Path $jar -Leaf
        Write-Info "  Found: $name"
    }
    $script:stepsSkipped++
}
else {
    Push-Location $bbnorsDir
    $built = Invoke-Checked "Gradle build (this may take a minute the first time)" {
        & .\gradlew.bat :bbnors-core:jar :bbnors-motion:jar :bbnors-engine:jar :bbnors-api:jar 2>&1 | Out-Host
    }
    Pop-Location

    if (-not $built) {
        $script:stepsFailed++
        Write-Host "`nBuild failed. Most common cause: JAVA_HOME not pointing to JDK 21." -ForegroundColor Red
        Write-Host "Current JAVA_HOME: $env:JAVA_HOME" -ForegroundColor Red
        exit 1
    }

    # Verify all JARs were created
    $missing = @()
    foreach ($jar in $requiredJars) {
        $jarPath = Join-Path $bbnorsDir $jar
        if (-not (Test-Path $jarPath)) {
            $missing += (Split-Path $jar -Leaf)
        }
    }
    if ($missing.Count -gt 0) {
        Write-Fail "Build succeeded but these JARs are missing: $($missing -join ', ')"
        $script:stepsFailed++
        exit 1
    }

    Write-Ok "All 4 bbnors JARs built successfully"
    $script:stepsPassed++
}

# ── Step 5: Clone RuneLite example-plugin ────────────────────────────────────

Write-Step "Step 5/9 — Getting RuneLite plugin template"

$pluginDir = Join-Path $InstallDir "bbnors-rl-plugin"

if (Test-Path (Join-Path $pluginDir ".git")) {
    Write-Skip "Plugin project already exists at $pluginDir"
    $script:stepsSkipped++
}
else {
    $cloned = Invoke-Checked "git clone example-plugin" {
        git clone "https://github.com/runelite/example-plugin.git" $pluginDir 2>&1 | Out-Host
    }
    if (-not $cloned) {
        $script:stepsFailed++
        Write-Host "`nFailed to clone example-plugin. Check your internet connection." -ForegroundColor Red
        exit 1
    }
    Write-Ok "Cloned RuneLite example-plugin to $pluginDir"
    $script:stepsPassed++
}

# ── Step 6: Write build.gradle.kts ───────────────────────────────────────────

Write-Step "Step 6/9 — Configuring build file"

$buildFile = Join-Path $pluginDir "build.gradle.kts"

# Calculate relative path from plugin dir to bbnors dir
# Both are under $InstallDir, so it's always ../bbnors
$relativeBbnors = "../bbnors"

$buildContent = @"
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

val runeLiteVersion = "$RuneLiteVersion"
val bbnorsDir = "$relativeBbnors"

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

dependencies {
    compileOnly("net.runelite:client:`$runeLiteVersion")
    compileOnly("org.projectlombok:lombok:1.18.30")
    annotationProcessor("org.projectlombok:lombok:1.18.30")

    implementation(files(
        "`$bbnorsDir/bbnors-core/build/libs/bbnors-core-0.1.0-SNAPSHOT.jar",
        "`$bbnorsDir/bbnors-motion/build/libs/bbnors-motion-0.1.0-SNAPSHOT.jar",
        "`$bbnorsDir/bbnors-engine/build/libs/bbnors-engine-0.1.0-SNAPSHOT.jar",
        "`$bbnorsDir/bbnors-api/build/libs/bbnors-api-0.1.0-SNAPSHOT.jar"
    ))

    testImplementation("junit:junit:4.13.2")
    testImplementation("net.runelite:client:`$runeLiteVersion")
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
"@

# Always overwrite — ensures the build file is correct even after updates
$buildContent | Set-Content -Path $buildFile -Encoding UTF8
Write-Ok "build.gradle.kts written"
$script:stepsPassed++

# ── Step 7: Copy adapter source files ────────────────────────────────────────

Write-Step "Step 7/9 — Copying adapter source code"

$adapterSrc = Join-Path $bbnorsDir "bbnors-runelite\src\main\java\org\bbnors\runelite"
$pluginSrc  = Join-Path $pluginDir "src\main\java\org\bbnors\runelite"

if (-not (Test-Path $adapterSrc)) {
    Write-Fail "Adapter source not found at $adapterSrc"
    $script:stepsFailed++
    exit 1
}

# Count source files
$sourceFiles = Get-ChildItem $adapterSrc -Filter "*.java"
$sourceCount = $sourceFiles.Count

if ($sourceCount -eq 0) {
    Write-Fail "No .java files found in $adapterSrc"
    $script:stepsFailed++
    exit 1
}

# Clean old files from the example plugin and copy fresh adapter source
# Remove everything under src/main/java to get rid of example plugin code
$mainJavaDir = Join-Path $pluginDir "src\main\java"
if (Test-Path $mainJavaDir) {
    # Only remove non-bbnors packages (the example plugin's package)
    Get-ChildItem $mainJavaDir -Directory | Where-Object { $_.Name -ne "org" } | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue
    # Also remove example plugin if it exists under a different package
    $exampleDir = Join-Path $mainJavaDir "com"
    if (Test-Path $exampleDir) { Remove-Item -Recurse -Force $exampleDir }
}

# Create target directory and copy files
New-Item -ItemType Directory -Path $pluginSrc -Force | Out-Null
Copy-Item "$adapterSrc\*.java" $pluginSrc -Force

# Verify copy
$copiedFiles = Get-ChildItem $pluginSrc -Filter "*.java"
$copiedCount = $copiedFiles.Count

if ($copiedCount -eq $sourceCount) {
    Write-Ok "Copied $copiedCount adapter files"
    $script:stepsPassed++
}
else {
    Write-Fail "Expected $sourceCount files but only copied $copiedCount"
    $script:stepsFailed++
    exit 1
}

# ── Step 8: Create test launcher ─────────────────────────────────────────────

Write-Step "Step 8/9 — Creating plugin launcher"

$launcherDir  = Join-Path $pluginDir "src\test\java\org\bbnors\runelite"
$launcherFile = Join-Path $launcherDir "BbnorsPluginTest.java"

$launcherContent = @"
package org.bbnors.runelite;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class BbnorsPluginTest {
    public static void main(String[] args) throws Exception {
        ExternalPluginManager.loadBuiltin(BbnorsPlugin.class);
        RuneLite.main(args);
    }
}
"@

New-Item -ItemType Directory -Path $launcherDir -Force | Out-Null
$launcherContent | Set-Content -Path $launcherFile -Encoding UTF8

if (Test-Path $launcherFile) {
    Write-Ok "Launcher created at src\test\java\...\BbnorsPluginTest.java"
    $script:stepsPassed++
}
else {
    Write-Fail "Failed to create launcher file"
    $script:stepsFailed++
    exit 1
}

# ── Step 9: Build the plugin ─────────────────────────────────────────────────

Write-Step "Step 9/9 — Building the RuneLite plugin"

Push-Location $pluginDir
$built = Invoke-Checked "Gradle build (first time downloads RuneLite — may take a few minutes)" {
    & .\gradlew.bat build 2>&1 | Out-Host
}
Pop-Location

if ($built) {
    Write-Ok "Plugin built successfully!"
    $script:stepsPassed++
}
else {
    $script:stepsFailed++
    Write-Host ""
    Write-Fail "Plugin build failed. Common fixes:"
    Write-Info "  - Make sure JAVA_HOME points to JDK 21: $env:JAVA_HOME"
    Write-Info "  - Try: .\gradlew.bat --refresh-dependencies build"
    Write-Info "  - Check the error output above for details"
    Write-Info ""
    Write-Info "You can re-run this script after fixing the issue."
    exit 1
}

# ── Summary ──────────────────────────────────────────────────────────────────

Write-Host ""
Write-Host "============================================" -ForegroundColor Green
Write-Host "  Setup complete!" -ForegroundColor Green
Write-Host "============================================" -ForegroundColor Green
Write-Host ""
Write-Host "  Steps passed:  $($script:stepsPassed)" -ForegroundColor Green
Write-Host "  Steps skipped: $($script:stepsSkipped)" -ForegroundColor Yellow
Write-Host "  Steps failed:  $($script:stepsFailed)" -ForegroundColor $(if ($script:stepsFailed -gt 0) { "Red" } else { "Green" })
Write-Host ""
Write-Host "  bbnors:  $bbnorsDir" -ForegroundColor Gray
Write-Host "  plugin:  $pluginDir" -ForegroundColor Gray
Write-Host ""

if (-not $SkipRun) {
    Write-Host "To launch RuneLite with the bbnors plugin:" -ForegroundColor Cyan
    Write-Host ""
    Write-Host "  cd `"$pluginDir`"" -ForegroundColor White
    Write-Host "  .\gradlew.bat run" -ForegroundColor White
    Write-Host ""
    Write-Host "Once RuneLite opens:" -ForegroundColor Cyan
    Write-Host "  1. Click the wrench icon (top right)" -ForegroundColor White
    Write-Host "  2. Find 'bbnors' in the plugin list and toggle it ON" -ForegroundColor White
    Write-Host "  3. Log into your OSRS account" -ForegroundColor White
    Write-Host "  4. Expand the bbnors config to set a Script ID:" -ForegroundColor White
    Write-Host "       'chickens'   - attacks nearby chickens" -ForegroundColor Gray
    Write-Host "       'woodcutter' - chops nearby trees" -ForegroundColor Gray
    Write-Host "  5. Toggle 'Run Script' ON to start" -ForegroundColor White
    Write-Host ""

    $launch = Read-Host "Launch RuneLite now? (y/n)"
    if ($launch -eq 'y' -or $launch -eq 'Y') {
        Write-Host ""
        Write-Host "Launching RuneLite..." -ForegroundColor Cyan
        Write-Host "(Close RuneLite or press Ctrl+C to stop)" -ForegroundColor Gray
        Write-Host ""
        Push-Location $pluginDir
        & .\gradlew.bat run
        Pop-Location
    }
}
