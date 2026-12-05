# Builds SentraLauncher.apk without Gradle. Usage: powershell -ExecutionPolicy Bypass -File build.ps1 [-Install]
param([switch]$Install, [ValidateSet('launcher', 'companion', 'bitacora')][string]$App = 'launcher')
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
# Paths: environment variables first (GitHub Actions), then the defaults of this laptop.
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { 'C:\Program Files (x86)\Android\android-sdk' }
$bt = (Get-ChildItem "$sdk\build-tools" | Where-Object Name -match '^\d+\.\d+\.\d+$' | Sort-Object { [version]$_.Name } | Select-Object -Last 1).FullName
$androidJar = "$sdk\platforms\android-35\android.jar"
$jdk = if ($env:JAVA_HOME) { "$env:JAVA_HOME\bin" } else { 'C:\Program Files\Android\openjdk\jdk-21.0.8\bin' }
$env:JAVA_HOME = Split-Path $jdk
$env:Path = "$jdk;$env:Path"
$adb = if ($env:ADB) { $env:ADB } else { "$env:USERPROFILE\platform-tools\adb.exe" }
$out = "$root\build"
$appRoot = if ($App -eq 'launcher') { $root } else { "$root\apps\$App" }
$apkName = switch ($App) { 'launcher' { 'SentraLauncher.apk' } 'companion' { 'SentraCompanion.apk' } 'bitacora' { 'SentraBitacora.apk' } }
if (-not (Test-Path "$appRoot\AndroidManifest.xml")) { throw "No existe la app $App en $appRoot" }
$minApi = if ($App -eq 'companion') { 29 } else { 26 }

if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory -Force "$out\gen", "$out\classes", "$out\dex" | Out-Null

function Invoke-Step($name, [scriptblock]$cmd) {
    Write-Host "==> $name"
    & $cmd
    if ($LASTEXITCODE -ne 0) { throw "$name failed ($LASTEXITCODE)" }
}

Invoke-Step 'aapt2 compile' { & "$bt\aapt2.exe" compile --dir "$appRoot\res" -o "$out\res.zip" }
Invoke-Step 'aapt2 link' { & "$bt\aapt2.exe" link -o "$out\base.apk" -I $androidJar --manifest "$appRoot\AndroidManifest.xml" --java "$out\gen" "$out\res.zip" }

$sources = @(Get-ChildItem -Recurse "$appRoot\src", "$out\gen" -Filter *.java | ForEach-Object FullName)
Invoke-Step 'javac' { & "$jdk\javac.exe" -nowarn -Xlint:-options --release 8 -encoding UTF-8 -classpath $androidJar -d "$out\classes" @sources }

$classes = @(Get-ChildItem -Recurse "$out\classes" -Filter *.class | ForEach-Object FullName)
Invoke-Step 'd8' { & "$bt\d8.bat" --release --min-api $minApi --lib $androidJar --output "$out\dex" @classes }

Write-Host '==> add classes.dex'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open("$out\base.apk", 'Update')
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$out\dex\classes.dex", 'classes.dex') | Out-Null
$zip.Dispose()

Invoke-Step 'zipalign' { & "$bt\zipalign.exe" -f 4 "$out\base.apk" "$out\aligned.apk" }

$ks = "$root\sentra.keystore"
if (-not (Test-Path $ks)) {
    Invoke-Step 'keytool' { & "$jdk\keytool.exe" -genkeypair -keystore $ks -storepass android -keypass android -alias sentra -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Sentra Launcher' }
}
Invoke-Step 'apksigner' { & "$bt\apksigner.bat" sign --ks $ks --ks-pass pass:android --key-pass pass:android --out "$root\$apkName" "$out\aligned.apk" }
Write-Host "OK -> $root\$apkName"

if ($Install) {
    Invoke-Step 'install' { & $adb install -r "$root\$apkName" }
}

