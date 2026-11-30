# Native tools write progress to stderr; rely on explicit $LASTEXITCODE checks.
$ErrorActionPreference = 'Continue'

# Build-tools 34.0.0 ships R8 8.2.2, whose d8 crashes with an internal
# NullPointerException on ordinary anonymous inner classes. 37.0.0 dexes the
# identical input fine, so the build pins 37.0.0.
$app  = 'C:\Users\orson.JOON\Tools\iqbot-app'
$sdk  = 'C:\Users\orson.JOON\Tools\android-sdk'
$bt   = Join-Path $sdk 'build-tools\37.0.0'
$jar  = Join-Path $sdk 'platforms\android-34\android.jar'
$jdk  = 'C:\Program Files\Microsoft\jdk-21.0.13.21-hotspot'

$aapt2    = Join-Path $bt 'aapt2.exe'
$d8       = Join-Path $bt 'd8.bat'
$zipalign = Join-Path $bt 'zipalign.exe'
$apksign  = Join-Path $bt 'apksigner.bat'
$javac    = Join-Path $jdk 'bin\javac.exe'
$jarbin   = Join-Path $jdk 'bin\jar.exe'
$keytool  = Join-Path $jdk 'bin\keytool.exe'

$env:JAVA_HOME = $jdk
$env:PATH = "$jdk\bin;$env:PATH"

$build = Join-Path $app 'build'
if (Test-Path $build) { Remove-Item $build -Recurse -Force }
New-Item -ItemType Directory -Path $build, "$build\res", "$build\gen", "$build\classes", "$build\dex" -Force | Out-Null

function Step($n) { Write-Host "`n=== $n ===" }

Step '1/9 aapt2 compile resources'
& $aapt2 compile --dir (Join-Path $app 'res') -o (Join-Path $build 'res.zip')
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed ($LASTEXITCODE)" }
"res.zip: {0} bytes" -f (Get-Item (Join-Path $build 'res.zip')).Length

Step '2/9 aapt2 link'
& $aapt2 link `
    -o (Join-Path $build 'base.apk') `
    -I $jar `
    --manifest (Join-Path $app 'AndroidManifest.xml') `
    -R (Join-Path $build 'res.zip') `
    --java (Join-Path $build 'gen') `
    --min-sdk-version 26 `
    --target-sdk-version 34 `
    --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed ($LASTEXITCODE)" }
"base.apk: {0} bytes" -f (Get-Item (Join-Path $build 'base.apk')).Length

Step '3/9 javac'
$srcs = @()
$srcs += (Get-ChildItem (Join-Path $app 'src') -Recurse -Filter *.java | ForEach-Object { $_.FullName })
$srcs += (Get-ChildItem (Join-Path $build 'gen') -Recurse -Filter *.java | ForEach-Object { $_.FullName })
"sources: {0}" -f $srcs.Count
$argfile = Join-Path $build 'sources.txt'
$srcs | Set-Content $argfile -Encoding ascii
& $javac --release 8 -nowarn -encoding UTF-8 -classpath $jar -d (Join-Path $build 'classes') "@$argfile"
if ($LASTEXITCODE -ne 0) { throw "javac failed ($LASTEXITCODE)" }
"classes: {0}" -f (Get-ChildItem (Join-Path $build 'classes') -Recurse -Filter *.class).Count

Step '4/9 pack classes.jar'
Push-Location (Join-Path $build 'classes')
& $jarbin cf (Join-Path $build 'classes.jar') .
$rc = $LASTEXITCODE
Pop-Location
if ($rc -ne 0) { throw "jar cf failed ($rc)" }
"classes.jar: {0} bytes" -f (Get-Item (Join-Path $build 'classes.jar')).Length

Step '5/9 d8 (dex)'
& $d8 --release --min-api 26 --lib $jar `
    --output (Join-Path $build 'dex') (Join-Path $build 'classes.jar')
if ($LASTEXITCODE -ne 0) { throw "d8 failed ($LASTEXITCODE)" }
"classes.dex: {0} bytes" -f (Get-Item (Join-Path $build 'dex\classes.dex')).Length

Step '6/9 add dex to apk'
Copy-Item (Join-Path $build 'base.apk') (Join-Path $build 'unsigned.apk') -Force
Push-Location (Join-Path $build 'dex')
& $jarbin ufM (Join-Path $build 'unsigned.apk') 'classes.dex'
$rc = $LASTEXITCODE
Pop-Location
if ($rc -ne 0) { throw "jar uf failed ($rc)" }

Step '7/9 zipalign'
& $zipalign -f -p 4 (Join-Path $build 'unsigned.apk') (Join-Path $build 'aligned.apk')
if ($LASTEXITCODE -ne 0) { throw "zipalign failed ($LASTEXITCODE)" }
& $zipalign -c -v 4 (Join-Path $build 'aligned.apk') | Select-Object -Last 1

Step '8/9 signing key'
$ks = Join-Path $app 'iqbot-release.keystore'
if (-not (Test-Path $ks)) {
    & $keytool -genkeypair -keystore $ks -alias iqbot -keyalg RSA -keysize 2048 `
        -validity 10950 -storepass iqbot123 -keypass iqbot123 `
        -dname "CN=I-Qbot Control, O=Local build, C=NL" 2>$null
    if ($LASTEXITCODE -ne 0) { throw "keytool failed ($LASTEXITCODE)" }
    "created keystore: $ks"
} else {
    "reusing keystore: $ks"
}

Step '9/9 apksigner'
$out = Join-Path $app 'iqbot-control.apk'
& $apksign sign --ks $ks --ks-pass pass:iqbot123 --key-pass pass:iqbot123 `
    --min-sdk-version 26 --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true `
    --out $out (Join-Path $build 'aligned.apk')
if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed ($LASTEXITCODE)" }

Write-Host "`n=== verify signature ==="
& $apksign verify --print-certs $out
Write-Host "`n=== manifest as Android sees it ==="
& $aapt2 dump badging $out | Select-String -Pattern 'package|launchable-activity|sdkVersion|uses-permission|application-label' | Out-String
"APK: $out"
"size: {0} bytes" -f (Get-Item $out).Length
