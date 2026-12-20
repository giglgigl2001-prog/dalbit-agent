<#
Builds a signed Dalbit release APK without writing the password to any file.

- Creates the keystore (PKCS12, RSA 4096, alias "dalbit") if it does not exist yet.
- Asks for the password in this window with hidden input, hands it to keytool and Gradle through
  an environment variable of this process only, and removes it again when the build ends.
- android/keystore.properties gets only the keystore path and alias (it is git-ignored).

Usage (Windows PowerShell):
  powershell -NoProfile -ExecutionPolicy Bypass -File android\build-release.ps1 -Keystore D:\keys\dalbit-release.jks [-OutDir D:\out]

Keep the keystore and its password safe and backed up: every future update must be signed with the same key.
#>
param(
    [Parameter(Mandatory = $true)][string]$Keystore,
    [string]$Alias = "dalbit",
    [string]$OutDir = ""
)
$ErrorActionPreference = "Stop"
$android = $PSScriptRoot

function Read-Secret([string]$prompt) {
    $secure = Read-Host -AsSecureString $prompt
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}

$new = -not (Test-Path -LiteralPath $Keystore)
if ($new) {
    Write-Host "A new signing key will be created at $Keystore"
    $pw = Read-Secret "New keystore password (at least 8 characters)"
    if ($pw.Length -lt 8) { throw "The password must have at least 8 characters. Nothing was created." }
    $again = Read-Secret "Type the same password again"
    if ($pw -cne $again) { throw "The two passwords differ. Nothing was created." }
    $again = $null
} else {
    $pw = Read-Secret "Keystore password"
}
$env:DALBIT_STORE_PASSWORD = $pw
$pw = $null
# A DALBIT_KEY_PASSWORD left over in this shell would win over the store password in Gradle. The keystores
# this script makes are PKCS12, where the key password is the store password, so clear it for the build
# and put any earlier value back at the end.
$prevKeyPw = $env:DALBIT_KEY_PASSWORD
Remove-Item Env:DALBIT_KEY_PASSWORD -ErrorAction SilentlyContinue

try {
    if ($new) {
        $dir = Split-Path -Parent $Keystore
        if ($dir) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
        & keytool -genkeypair -keystore $Keystore -storetype PKCS12 -alias $Alias -keyalg RSA -keysize 4096 `
            -validity 10950 -dname "CN=Dalbit" -storepass:env DALBIT_STORE_PASSWORD
        if ($LASTEXITCODE -ne 0) { throw "keytool could not create the keystore." }
    }
    $ksPath = (Resolve-Path -LiteralPath $Keystore).Path -replace '\\', '/'
    [IO.File]::WriteAllText((Join-Path $android "keystore.properties"), "storeFile=$ksPath`nkeyAlias=$Alias`n", (New-Object Text.UTF8Encoding $false))

    Push-Location $android
    try {
        & .\gradlew.bat --no-daemon --console=plain testDebugUnitTest assembleRelease
        if ($LASTEXITCODE -ne 0) { throw "The Gradle build failed." }
    } finally { Pop-Location }
} finally {
    Remove-Item Env:DALBIT_STORE_PASSWORD -ErrorAction SilentlyContinue
    if ($null -ne $prevKeyPw) { $env:DALBIT_KEY_PASSWORD = $prevKeyPw }
    $prevKeyPw = $null
}

$apk = Join-Path $android "app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path -LiteralPath $apk)) { throw "No signed APK was produced (expected $apk)." }
$version = ([regex]::Match((Get-Content -Raw (Join-Path $android "app\build.gradle.kts")), 'versionName\s*=\s*"([^"]+)"')).Groups[1].Value
if (-not $OutDir) { $OutDir = Join-Path $android "app\build\outputs\apk\release" }
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$out = Join-Path $OutDir "Dalbit-$version.apk"
Copy-Item -LiteralPath $apk -Destination $out -Force
$sha = (Get-FileHash -Algorithm SHA256 -LiteralPath $out).Hash.ToLower()
Set-Content -LiteralPath "$out.sha256" -Value "$sha  Dalbit-$version.apk" -Encoding ascii

$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
$apksigner = Get-ChildItem -Path (Join-Path $sdk "build-tools") -Filter apksigner.bat -Recurse -ErrorAction SilentlyContinue |
    Sort-Object FullName -Descending | Select-Object -First 1
Write-Host ""
Write-Host "Signed APK : $out"
Write-Host "SHA-256    : $sha"
if (-not $apksigner) {
    Write-Warning "apksigner was not found under $sdk\build-tools, so the signature was NOT checked. Run 'apksigner verify --print-certs' on the APK before you publish it."
    exit 1
}
# stdout only: on Windows PowerShell 5.1, 2>&1 on a native tool turns its warnings into terminating errors here.
$check = @(& $apksigner.FullName verify --print-certs $out)
if ($LASTEXITCODE -ne 0 -or -not ($check -match "certificate SHA-256")) {
    $check | ForEach-Object { Write-Host $_ }
    throw "apksigner did not accept the signature of $out. Do not publish this APK."
}
$check | Where-Object { $_ -match "certificate (DN|SHA-256)" } | ForEach-Object { Write-Host $_ }
Write-Host "Done. Keep the keystore and its password backed up."
