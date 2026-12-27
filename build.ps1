param(
    [string]$Sdk = "${env:LOCALAPPDATA}/Android/Sdk",
    [string]$BuildTools = '36.0.0',
    [string]$Platform = 'android-37.0',
    [string]$SigningKey = '',
    [string]$SigningAlias = 'adbkike'
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$root = $PSScriptRoot
if (!(Test-Path -LiteralPath $Sdk) -and $env:ANDROID_HOME) { $Sdk = $env:ANDROID_HOME }
$tools = Join-Path $Sdk "build-tools/$BuildTools"
$androidJar = Join-Path $Sdk "platforms/$Platform/android.jar"
if (!(Test-Path -LiteralPath $androidJar)) { throw "No se encontró $androidJar. Indica la ruta del SDK con -Sdk." }
$source = Join-Path $root 'app/src/main'
$build = Join-Path $root 'build'
$localKey = Join-Path $root '.signing/adbkike.jks'
$key = $SigningKey
if (!$key) {
    $key = $localKey
    $env:ADBKIKE_SIGNING_PASSWORD = 'adbkike-local'
}
if (!$env:ADBKIKE_SIGNING_PASSWORD) { throw 'Configura ADBKIKE_SIGNING_PASSWORD para la clave de firma indicada.' }
if (!(Test-Path -LiteralPath $key)) {
    if ($key -ne $localKey) { throw 'No se encontró la clave de firma indicada.' }
    New-Item -ItemType Directory -Force (Split-Path -Parent $key) | Out-Null
    & keytool -genkeypair -keystore $key -storepass:env ADBKIKE_SIGNING_PASSWORD -keypass:env ADBKIKE_SIGNING_PASSWORD -alias $SigningAlias -keyalg RSA -keysize 2048 -validity 3650 -dname 'CN=ADBkike local'
}
New-Item -ItemType Directory -Force "$build/classes","$build/dex" | Out-Null
$javaFiles = @(Get-ChildItem -LiteralPath "$source/java" -Recurse -Filter '*.java' | Select-Object -ExpandProperty FullName)
& javac -encoding UTF-8 --release 8 -classpath $androidJar -d "$build/classes" @javaFiles
# Evita el límite de longitud de cmd.exe al invocar d8.bat en Windows.
& jar cf "$build/classes.jar" -C "$build/classes" .
& "$tools/d8.bat" --min-api 29 --lib $androidJar --output "$build/dex" "$build/classes.jar"
& "$tools/aapt2.exe" compile --dir "$source/res" -o "$build/resources.zip"
& "$tools/aapt2.exe" link -I $androidJar --manifest "$source/AndroidManifest.xml" -A "$source/assets" -o "$build/unsigned.apk" "$build/resources.zip"
Push-Location "$build/dex"
try {
    & "$tools/aapt.exe" add "$build/unsigned.apk" classes.dex
} finally {
    Pop-Location
}
& "$tools/zipalign.exe" -f 4 "$build/unsigned.apk" "$build/aligned.apk"
& "$tools/apksigner.bat" sign --v4-signing-enabled false --ks $key --ks-key-alias $SigningAlias --ks-pass env:ADBKIKE_SIGNING_PASSWORD --out "$build/Herramientas-ADB.apk" "$build/aligned.apk"
& "$tools/apksigner.bat" verify "$build/Herramientas-ADB.apk"
Write-Output "$build/Herramientas-ADB.apk"

