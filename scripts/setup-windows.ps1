#Requires -Version 5.1
<#
.SYNOPSIS
    bbnors Windows setup script - installs and configures everything automatically.

.DESCRIPTION
    Run this in PowerShell to set up bbnors + RuneLite adapter from scratch.
    Safe to re-run: skips steps that are already done, picks up where it left off.

    Updating an existing clone never discards local work. The clone is only fast-forwarded to
    origin/main when it is on main with no local changes and no local commits. Otherwise the
    script stops and says what is there, unless you choose:
      -NoUpdate    build the clone exactly as it is (no fetch, no reset)
      -ForceReset  discard local changes and match origin/main; they are saved first in a git stash
                   and a backup branch, and the script prints how to get them back

.PARAMETER NoUpdate
    Do not fetch or update the bbnors clone; build what is on disk (e.g. a patch under test).

.PARAMETER ForceReset
    Reset the clone to origin/main even with local changes or commits (backed up first).

.EXAMPLE
    Set-ExecutionPolicy -Scope CurrentUser -ExecutionPolicy RemoteSigned -Force
    .\setup-windows.ps1

.EXAMPLE
    .\setup-windows.ps1 -NoUpdate -SkipRun     # build a locally applied patch without touching it
#>

param(
    [string]$InstallDir = "$HOME",
    [string]$RuneLiteVersion = "latest.release",
    [switch]$SkipRun,
    [switch]$NoUpdate,
    [switch]$ForceReset
)

$ErrorActionPreference = "Stop"

if ($NoUpdate -and $ForceReset) {
    Write-Host "Choose one: -NoUpdate (keep the clone as it is) or -ForceReset (discard local changes)." -ForegroundColor Red
    exit 1
}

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
        # Temporarily allow stderr output without terminating (Gradle, git, java
        # all write informational messages to stderr that are not errors)
        $oldPref = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        & $block
        $ErrorActionPreference = $oldPref
        if ($LASTEXITCODE -and $LASTEXITCODE -ne 0) {
            throw "Command exited with code $LASTEXITCODE"
        }
        return $true
    }
    catch {
        $ErrorActionPreference = $oldPref
        Write-Fail "$description"
        Write-Host "    Error: $_" -ForegroundColor Red
        return $false
    }
}

$script:stepsPassed = 0
$script:stepsSkipped = 0
$script:stepsFailed = 0

# ── Step 1: Check Java 21 ───────────────────────────────────────────────────

Write-Step "Step 1/10 - Checking Java 21"

$javaOk = $false
if (Test-Command "java") {
    $ErrorActionPreference = "Continue"
    $javaVer = (& java -version 2>&1) -join ' ' | Select-Object -First 1
    $ErrorActionPreference = "Stop"
    if ("$javaVer" -match '"21\.' -or "$javaVer" -match ' 21\.') {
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
    $adoptiumPath = 'C:\Program Files\Eclipse Adoptium'
    if (Test-Path $adoptiumPath) {
        $jdk21 = Get-ChildItem $adoptiumPath -Directory | Where-Object { $_.Name -match "jdk-21" } | Select-Object -First 1
        if ($jdk21) {
            $jdkHome = $jdk21.FullName
            $jdkBin = Join-Path $jdkHome 'bin'
            Write-Info ""
            Write-Info "Found JDK 21 at $jdkHome but it is not on your PATH."
            Write-Info "Fixing JAVA_HOME and PATH now..."
            [System.Environment]::SetEnvironmentVariable("JAVA_HOME", $jdkHome, "User")
            $currentPath = [System.Environment]::GetEnvironmentVariable("Path", "User")
            if ($currentPath -notlike "*$jdkBin*") {
                $newPath = $currentPath + ';' + $jdkBin
                [System.Environment]::SetEnvironmentVariable("Path", $newPath, "User")
            }
            # Update current session
            $env:JAVA_HOME = $jdkHome
            $env:Path = $env:Path + ';' + $jdkBin

            # Re-check
            $ErrorActionPreference = "Continue"
            $javaVer = (& java -version 2>&1) -join ' ' | Select-Object -First 1
            $ErrorActionPreference = "Stop"
            if ("$javaVer" -match '"21\.' -or "$javaVer" -match ' 21\.') {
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
    $javaExe = Join-Path $env:JAVA_HOME 'bin\java.exe'
    if (Test-Path $javaExe) {
        Write-Ok "JAVA_HOME is set: $env:JAVA_HOME"
    }
    else {
        Write-Fail "JAVA_HOME is set but java.exe not found there"
        Write-Info "Fix: Set JAVA_HOME to the JDK root folder (not the bin subfolder)"
    }
}
else {
    Write-Info "JAVA_HOME not set (may cause Gradle issues). Trying to set it..."
    $adoptiumPath = 'C:\Program Files\Eclipse Adoptium'
    if (Test-Path $adoptiumPath) {
        $jdk21 = Get-ChildItem $adoptiumPath -Directory | Where-Object { $_.Name -match "jdk-21" } | Select-Object -First 1
        if ($jdk21) {
            $jdkHome = $jdk21.FullName
            [System.Environment]::SetEnvironmentVariable("JAVA_HOME", $jdkHome, "User")
            $env:JAVA_HOME = $jdkHome
            Write-Ok "Set JAVA_HOME to $jdkHome"
        }
    }
}

# ── Step 2: Check Git ────────────────────────────────────────────────────────

Write-Step "Step 2/10 - Checking Git"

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

Write-Step "Step 3/10 - Getting bbnors source code"

$bbnorsDir = Join-Path $InstallDir "bbnors"

# Updating never silently discards local work (Phase 4 review, 2026-12-03). The old behaviour,
# "git reset --hard origin/main" on every run, erased uncommitted patches and local commits and
# then reported success.
$pulled = $false        # the source changed, so the JARs must be rebuilt
$forceRebuild = $false  # build what is on disk even if JARs exist (-NoUpdate / local changes)

# Output lines of a read-only git command as an array (empty array = no output), or $null if git
# failed. The leading comma stops PowerShell from unrolling an empty array into $null.
function Get-GitLines {
    param([string[]]$GitArgs)
    $ErrorActionPreference = 'Continue'   # Windows PowerShell 5.1: stderr must not terminate the script
    $out = & git -C $bbnorsDir @GitArgs 2>$null
    if ($LASTEXITCODE -ne 0) { return $null }
    $lines = @($out | Where-Object { "$_" -ne '' } | ForEach-Object { "$_" })
    return ,$lines
}

if (Test-Path (Join-Path $bbnorsDir ".git")) {
    if ($NoUpdate) {
        $head = Get-GitLines @('rev-parse', '--short', 'HEAD')
        $dirty = Get-GitLines @('status', '--porcelain')
        $n = if ($null -eq $dirty) { '?' } else { $dirty.Count }
        Write-Skip "-NoUpdate: using the clone at $bbnorsDir as it is (HEAD $head, $n changed file(s)); not fetching"
        $forceRebuild = $true
        $script:stepsSkipped++
    }
    else {
        Write-Info "Checking for local changes before updating..."
        $fetched = Invoke-Checked "git fetch origin" { git -C $bbnorsDir fetch origin 2>&1 | Out-Host }
        $branch  = Get-GitLines @('rev-parse', '--abbrev-ref', 'HEAD')
        $dirty   = Get-GitLines @('status', '--porcelain')
        $ahead   = @()
        if ($fetched) { $ahead = Get-GitLines @('rev-list', 'origin/main..HEAD') }
        if ($null -eq $branch -or $null -eq $dirty -or $null -eq $ahead) {
            Write-Fail "Could not read the state of $bbnorsDir (is it a git clone?). Nothing was changed."
            $script:stepsFailed++
            exit 1
        }
        $local = @()
        if ("$branch" -ne 'main') { $local += "on branch '$branch', not main" }
        if ($dirty.Count -gt 0) { $local += "$($dirty.Count) uncommitted change(s)" }
        if ($ahead.Count -gt 0) { $local += "$($ahead.Count) local commit(s) not on origin/main" }

        if (-not $fetched) {
            Write-Info "Fetch failed (maybe no internet). Continuing with the existing code, unchanged."
            $forceRebuild = $dirty.Count -gt 0
            $script:stepsSkipped++
        }
        elseif ($local.Count -gt 0 -and -not $ForceReset) {
            Write-Fail "Not updating ${bbnorsDir}: it has local work that an update would discard:"
            foreach ($l in $local) { Write-Info "  - $l" }
            foreach ($d in ($dirty | Select-Object -First 20)) { Write-Info "      $d" }
            foreach ($c in ($ahead | Select-Object -First 10)) { Write-Info "      commit $c" }
            Write-Host ""
            Write-Host "Nothing was changed. Re-run with one of:" -ForegroundColor Yellow
            Write-Host "  .\setup-windows.ps1 -NoUpdate     # build your local tree as it is" -ForegroundColor White
            Write-Host "  .\setup-windows.ps1 -ForceReset   # back it up, then match origin/main" -ForegroundColor White
            Write-Host "or commit / stash your work yourself first." -ForegroundColor Yellow
            $script:stepsFailed++
            exit 1
        }
        elseif ($local.Count -gt 0) {
            # -ForceReset: explicitly authorised. Back everything up first, and say where.
            $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
            $backupBranch = "setup-backup-$stamp"
            Write-Info "-ForceReset: backing up local work before matching origin/main"
            $saved = Invoke-Checked "save HEAD as branch $backupBranch" { git -C $bbnorsDir branch $backupBranch HEAD 2>&1 | Out-Host }
            if (-not $saved) { Write-Fail "Nothing was changed."; $script:stepsFailed++; exit 1 }
            Write-Ok "HEAD saved as branch $backupBranch"
            if ($dirty.Count -gt 0) {
                $stashed = Invoke-Checked "stash local changes" {
                    git -C $bbnorsDir stash push --include-untracked -m "setup-windows backup $stamp" 2>&1 | Out-Host
                }
                $stillDirty = Get-GitLines @('status', '--porcelain')
                if (-not $stashed -or $null -eq $stillDirty -or $stillDirty.Count -gt 0) {
                    Write-Fail "Could not stash every local change. Nothing was reset."
                    $script:stepsFailed++
                    exit 1
                }
                Write-Ok "Uncommitted changes saved in git stash ('setup-windows backup $stamp')"
            }
            $reset = Invoke-Checked "switch to main and reset to origin/main" {
                git -C $bbnorsDir checkout -B main origin/main 2>&1 | Out-Host
            }
            if (-not $reset) { $script:stepsFailed++; exit 1 }
            Write-Ok "Clone now matches origin/main"
            Write-Info "To get your work back:  git -C $bbnorsDir stash list   /   git -C $bbnorsDir log $backupBranch"
            $pulled = $true
            $script:stepsPassed++
        }
        else {
            # Clean, on main, nothing local: a fast-forward cannot lose anything.
            $before = Get-GitLines @('rev-parse', 'HEAD')
            $ff = Invoke-Checked "fast-forward to origin/main" { git -C $bbnorsDir merge --ff-only origin/main 2>&1 | Out-Host }
            if (-not $ff) {
                Write-Info "Fast-forward failed. Continuing with the existing code, unchanged."
                $script:stepsSkipped++
            }
            else {
                $after = Get-GitLines @('rev-parse', 'HEAD')
                $pulled = "$before" -ne "$after"
                if ($pulled) { Write-Ok "Updated to origin/main ($after)" } else { Write-Skip "Already up to date" }
                $script:stepsSkipped++
            }
        }
    }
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

Write-Step "Step 4/10 - Building bbnors JARs"

$jarNames = @(
    'bbnors-core-0.1.0-SNAPSHOT.jar',
    'bbnors-motion-0.1.0-SNAPSHOT.jar',
    'bbnors-engine-0.1.0-SNAPSHOT.jar',
    'bbnors-api-0.1.0-SNAPSHOT.jar',
    'bbnors-examples-0.1.0-SNAPSHOT.jar'
)
$jarModules = @('bbnors-core', 'bbnors-motion', 'bbnors-engine', 'bbnors-api', 'bbnors-examples')

$allJarsExist = $true
foreach ($i in 0..($jarModules.Count - 1)) {
    $jarPath = Join-Path $bbnorsDir (Join-Path $jarModules[$i] (Join-Path 'build' (Join-Path 'libs' $jarNames[$i])))
    if (-not (Test-Path $jarPath)) {
        $allJarsExist = $false
        break
    }
}

if ($allJarsExist -and -not $pulled -and -not $forceRebuild) {
    # Only skip if we didn't just update the source
    Write-Skip "All 5 bbnors JARs already built"
    foreach ($name in $jarNames) {
        Write-Info "  Found: $name"
    }
    $script:stepsSkipped++
}
else {
    if ($pulled) { Write-Info "Source updated - rebuilding JARs..." }
    elseif ($forceRebuild) { Write-Info "Building the local tree as it is on disk..." }
    Push-Location $bbnorsDir
    $built = Invoke-Checked "Gradle build (this may take a minute the first time)" {
        & .\gradlew.bat :bbnors-core:jar :bbnors-motion:jar :bbnors-engine:jar :bbnors-api:jar :bbnors-examples:jar 2>&1 | Out-Host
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
    foreach ($i in 0..($jarModules.Count - 1)) {
        $jarPath = Join-Path $bbnorsDir (Join-Path $jarModules[$i] (Join-Path 'build' (Join-Path 'libs' $jarNames[$i])))
        if (-not (Test-Path $jarPath)) {
            $missing += $jarNames[$i]
        }
    }
    if ($missing.Count -gt 0) {
        $missingList = $missing -join ', '
        Write-Fail "Build succeeded but these JARs are missing: $missingList"
        $script:stepsFailed++
        exit 1
    }

    Write-Ok "All 5 bbnors JARs built successfully"
    $script:stepsPassed++
}

# ── Step 5: Clone RuneLite example-plugin ────────────────────────────────────

Write-Step "Step 5/10 - Getting RuneLite plugin template"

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

Write-Step "Step 6/10 - Configuring build file"

$buildFile = Join-Path $pluginDir "build.gradle.kts"

# Remove the example-plugin's Groovy build file — Gradle prefers it over .kts
$oldBuildFile = Join-Path $pluginDir "build.gradle"
if (Test-Path $oldBuildFile) {
    Remove-Item $oldBuildFile -Force
    Write-Info "Removed old build.gradle (replaced by build.gradle.kts)"
}

# Use single-quoted here-string (no variable expansion) then replace placeholders
$buildContent = @'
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

val runeLiteVersion = "%%RUNELITE_VERSION%%"
val bbnorsDir = "%%BBNORS_DIR%%"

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
        "$bbnorsDir/bbnors-api/build/libs/bbnors-api-0.1.0-SNAPSHOT.jar",
        "$bbnorsDir/bbnors-examples/build/libs/bbnors-examples-0.1.0-SNAPSHOT.jar"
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
'@

# Replace placeholders with actual values
$buildContent = $buildContent -replace '%%RUNELITE_VERSION%%', $RuneLiteVersion
$buildContent = $buildContent -replace '%%BBNORS_DIR%%', '../bbnors'

# Always overwrite to ensure the build file is correct (UTF-8 without BOM)
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllText($buildFile, $buildContent, $utf8NoBom)
Write-Ok "build.gradle.kts written"
$script:stepsPassed++

# ── Step 7: Copy adapter source files ────────────────────────────────────────

Write-Step "Step 7/10 - Copying adapter source code"

$adapterSrc = Join-Path $bbnorsDir 'bbnors-runelite' | Join-Path -ChildPath 'src' | Join-Path -ChildPath 'main' | Join-Path -ChildPath 'java' | Join-Path -ChildPath 'org' | Join-Path -ChildPath 'bbnors' | Join-Path -ChildPath 'runelite'
$pluginSrc  = Join-Path $pluginDir 'src' | Join-Path -ChildPath 'main' | Join-Path -ChildPath 'java' | Join-Path -ChildPath 'org' | Join-Path -ChildPath 'bbnors' | Join-Path -ChildPath 'runelite'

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

# Clean old example plugin code from both main and test source trees
foreach ($tree in @('main', 'test')) {
    $javaDir = Join-Path $pluginDir 'src' | Join-Path -ChildPath $tree | Join-Path -ChildPath 'java'
    if (Test-Path $javaDir) {
        $comDir = Join-Path $javaDir 'com'
        if (Test-Path $comDir) { Remove-Item -Recurse -Force $comDir }
    }
}

# Create target directory and copy files
New-Item -ItemType Directory -Path $pluginSrc -Force | Out-Null
Copy-Item (Join-Path $adapterSrc '*.java') $pluginSrc -Force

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

Write-Step "Step 8/10 - Creating plugin launcher"

$launcherDir  = Join-Path $pluginDir 'src' | Join-Path -ChildPath 'test' | Join-Path -ChildPath 'java' | Join-Path -ChildPath 'org' | Join-Path -ChildPath 'bbnors' | Join-Path -ChildPath 'runelite'
$launcherFile = Join-Path $launcherDir "BbnorsPluginTest.java"

$launcherContent = @'
package org.bbnors.runelite;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class BbnorsPluginTest {
    public static void main(String[] args) throws Exception {
        ExternalPluginManager.loadBuiltin(BbnorsPlugin.class);
        RuneLite.main(args);
    }
}
'@

New-Item -ItemType Directory -Path $launcherDir -Force | Out-Null
# Write UTF-8 WITHOUT BOM — PowerShell 5.1's -Encoding UTF8 adds a BOM that Java rejects
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllText($launcherFile, $launcherContent, $utf8NoBom)

if (Test-Path $launcherFile) {
    Write-Ok 'Launcher created: BbnorsPluginTest.java'
    $script:stepsPassed++
}
else {
    Write-Fail "Failed to create launcher file"
    $script:stepsFailed++
    exit 1
}

# ── Step 9: Build the plugin ─────────────────────────────────────────────────

Write-Step "Step 9/10 - Building the RuneLite plugin"

Push-Location $pluginDir
$built = Invoke-Checked "Gradle build (first time downloads RuneLite - may take a few minutes)" {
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
    Write-Info "  - Try running: .\gradlew.bat --refresh-dependencies build"
    Write-Info "  - Check the error output above for details"
    Write-Info ""
    Write-Info "You can re-run this script after fixing the issue."
    exit 1
}

# ── Step 10: Check Jagex Account credentials ────────────────────────────────

Write-Step "Step 10/10 - Checking Jagex Account credentials"

# If the user has a Jagex Account, they need credentials.properties to log in
# via the dev launcher.  See: https://github.com/runelite/runelite/wiki/Using-Jagex-Accounts
$credFile = Join-Path $HOME '.runelite' | Join-Path -ChildPath 'credentials.properties'

if (Test-Path $credFile) {
    Write-Ok "Jagex credentials found at $credFile"
    Write-Info "The dev launcher (gradlew run) will be able to log in with your Jagex Account."
    $script:stepsPassed++
}
else {
    Write-Skip "No credentials.properties found (needed for Jagex Account login)"
    Write-Info ""
    Write-Info "If you use a Jagex Account, do this ONE-TIME setup:"
    Write-Info "  1. Open 'RuneLite (configure)' from the Windows Start menu"
    Write-Info "  2. In 'Client arguments', add:  --insecure-write-credentials"
    Write-Info "  3. Click Save"
    Write-Info "  4. Launch RuneLite once via the Jagex Launcher"
    Write-Info "     -> RuneLite saves your session to .runelite\credentials.properties"
    Write-Info "  5. Now 'gradlew run' can log in with your Jagex Account!"
    Write-Info ""
    Write-Info "See: https://github.com/runelite/runelite/wiki/Using-Jagex-Accounts"
    $script:stepsSkipped++
}

# ── Summary ──────────────────────────────────────────────────────────────────

Write-Host ""
Write-Host "============================================" -ForegroundColor Green
Write-Host "  Setup complete!" -ForegroundColor Green
Write-Host "============================================" -ForegroundColor Green
Write-Host ""
Write-Host "  Steps passed:  $($script:stepsPassed)" -ForegroundColor Green
Write-Host "  Steps skipped: $($script:stepsSkipped)" -ForegroundColor Yellow
if ($script:stepsFailed -gt 0) {
    Write-Host "  Steps failed:  $($script:stepsFailed)" -ForegroundColor Red
} else {
    Write-Host "  Steps failed:  0" -ForegroundColor Green
}
Write-Host ""
Write-Host "  bbnors:  $bbnorsDir" -ForegroundColor Gray
Write-Host "  plugin:  $pluginDir" -ForegroundColor Gray
Write-Host ""

if (-not $SkipRun) {
    Write-Host "HOW TO RUN bbnors:" -ForegroundColor Cyan
    Write-Host ""
    Write-Host "  cd $pluginDir" -ForegroundColor White
    Write-Host "  .\gradlew.bat run" -ForegroundColor White
    Write-Host ""
    Write-Host "JAGEX ACCOUNT LOGIN (one-time setup):" -ForegroundColor Cyan
    Write-Host ""
    Write-Host "  If you have a Jagex Account, you need credentials for the dev launcher:" -ForegroundColor White
    Write-Host "  1. Open 'RuneLite (configure)' from the Start menu" -ForegroundColor White
    Write-Host "  2. Add  --insecure-write-credentials  to Client arguments" -ForegroundColor White
    Write-Host "  3. Click Save" -ForegroundColor White
    Write-Host "  4. Launch RuneLite once via the Jagex Launcher" -ForegroundColor White
    Write-Host "  5. Close RuneLite - credentials are now saved" -ForegroundColor White
    Write-Host "  6. Now 'gradlew run' can log in with your Jagex Account!" -ForegroundColor White
    Write-Host ""
    Write-Host "  Guide: https://github.com/runelite/runelite/wiki/Using-Jagex-Accounts" -ForegroundColor Gray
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

    $launch = Read-Host "Launch RuneLite now via dev launcher? (y/n)"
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
