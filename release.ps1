# Objavljivanje verzije: testovi, build, provera potpisa i paketa, GitHub release.
# Upotreba: .\release.ps1 [-Notes "Izmene na srpskom"] [-SkipPublish]
# Bez -Notes: odeljak "## [verzija]" iz CHANGELOG.md, a bez njega poruka poslednjeg commita.
# Verziju (versionCode/versionName) podigni u android\app\build.gradle.kts PRE pokretanja, pa commit i push.
param(
    [string]$Notes,
    [switch]$SkipPublish
)
$ErrorActionPreference = 'Stop'
# git piše UTF-8; bez ovoga PowerShell čita opis kao OEM i kvari č, š, ž i navodnike.
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$Name = 'zaduzenja'
$ExpectedPackage = 'com.zaduzenja.app'
$ExpectedSha1 = '1ba8c0aab7cd5be3af2c1099443d5c6375b06b55'
$Repo = "Sogli031/$Name"
$Gh = 'C:\Program Files\GitHub CLI\gh.exe'
Set-Location $PSScriptRoot

# Release se pravi samo iz commitovanog stanja, da APK odgovara tagu.
$Git = (Get-Command git -ErrorAction SilentlyContinue).Source
if (-not $Git) { $Git = 'C:\Program Files\Git\cmd\git.exe' }
$dirty = & $Git status --porcelain --untracked-files=no
if ($dirty) { throw "Ima necommitovanih izmena:`n$dirty" }

$gradle = Get-Content 'android\app\build.gradle.kts' -Raw
$version = [regex]::Match($gradle, 'versionName\s*=?\s*"([^"]+)"').Groups[1].Value
if (-not $version) { throw 'versionName nije nađen' }

if (-not $Notes -and (Test-Path CHANGELOG.md)) {
    $changelog = Get-Content CHANGELOG.md -Raw -Encoding UTF8
    $pattern = '(?ms)^## \[' + [regex]::Escape($version) + '\][^\n]*\n(.*?)(?=^## \[|\z)'
    $m = [regex]::Match($changelog, $pattern)
    if ($m.Success) { $Notes = $m.Groups[1].Value.Trim() }
}
if (-not $Notes) {
    # Poruka poslednjeg commita bez naslova verzije i potpisa koautora.
    $message = (& $Git log -1 --format=%B) | Where-Object { $_ -notmatch '^Co-Authored-By:' }
    $Notes = (($message | Select-Object -Skip 1) -join "`n").Trim()
    if (-not $Notes) { $Notes = ($message | Select-Object -First 1) }
}

Push-Location 'android'
try {
    .\gradlew.bat testDebugUnitTest assembleRelease
    if ($LASTEXITCODE -ne 0) { throw 'Build ili testovi su pali' }
} finally {
    Pop-Location
}

$apk = 'android\app\build\outputs\apk\release\app-release.apk'
$buildTools = "$env:LOCALAPPDATA\Android\Sdk\build-tools"
$apksigner = Get-ChildItem "$buildTools\*\apksigner.bat" | Sort-Object FullName | Select-Object -Last 1
$certs = & $apksigner.FullName verify --print-certs $apk
if ($LASTEXITCODE -ne 0) { throw 'apksigner verify nije prošao' }
$sha1 = ($certs | Select-String 'SHA-1 digest: (\w+)').Matches[0].Groups[1].Value
if ($sha1 -ne $ExpectedSha1) { throw "Pogrešan potpisni ključ: $sha1" }

$aapt2 = Get-ChildItem "$buildTools\*\aapt2.exe" | Sort-Object FullName | Select-Object -Last 1
$badging = (& $aapt2.FullName dump badging $apk | Select-Object -First 1)
if ($badging -notmatch "name='$ExpectedPackage'" -or $badging -notmatch "versionName='$([regex]::Escape($version))'") {
    throw "APK nije $ExpectedPackage $version`: $badging"
}

New-Item -ItemType Directory -Force release-out | Out-Null
$out = "release-out\$Name-v$version.apk"
Copy-Item $apk $out -Force
$mapping = 'android\app\build\outputs\mapping\release\mapping.txt'
if (Test-Path $mapping) { Copy-Item $mapping "release-out\mapping-v$version.txt" -Force }
$sha256 = (Get-FileHash $out -Algorithm SHA256).Hash.ToLower()
Write-Host "APK: $out  SHA-256: $sha256  potpis SHA-1: $sha1"

if ($SkipPublish) { return }
$head = & $Git rev-parse HEAD
$tagged = & $Git rev-parse -q --verify "refs/tags/v$version^{commit}"
if ($tagged) {
    if ($tagged -ne $head) { throw "Tag v$version već postoji na drugom commitu" }
} else {
    & $Git tag -a "v$version" -m "Verzija $version"
    if ($LASTEXITCODE -ne 0) { throw "Tag v$version nije napravljen" }
}
$notesFile = Join-Path $env:TEMP "$Name-notes-$version.md"
Set-Content -Path $notesFile -Value "$Notes`n`nSHA-256 APK-a: ``$sha256```nSHA-1 sertifikata: ``$sha1``" -Encoding UTF8
# Na GitHub ide pod stalnim imenom $Name.apk (jedini APK u release-u).
$publishedApk = Join-Path 'release-out' "$Name.apk"
Copy-Item $out $publishedApk -Force
& $Gh release create "v$version" $publishedApk --repo $Repo --title "Verzija $version" --notes-file $notesFile
if ($LASTEXITCODE -ne 0) { throw "GitHub release v$version nije napravljen" }
& $Git push origin "v$version"
if ($LASTEXITCODE -ne 0) { throw "Tag v$version nije push-ovan" }