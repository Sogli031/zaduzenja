# Objavljivanje verzije: testovi, build, provera potpisa i paketa, GitHub release.
# Upotreba: .\release.ps1 [-Notes "Izmene na srpskom"] [-SkipPublish]
# Bez -Notes: odeljak "## [verzija]" iz CHANGELOG.md, a bez njega poruka poslednjeg commita.
# Verziju (versionCode/versionName) podigni u android\app\build.gradle.kts PRE pokretanja, pa commit i push.
param(
    [string]$Notes,
    [switch]$SkipPublish,
    [switch]$AllowSensitive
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

# Provere pre objave: kod je push-ovan, a versionName i versionCode su veći od poslednje objave.
# Telefon ne nudi istu ili stariju verziju, a APK sa manjim versionCode-om odbija da instalira.
if (-not $SkipPublish) {
    & $Git fetch --quiet origin
    if ($LASTEXITCODE -ne 0) { throw 'git fetch nije uspeo' }
    $branch = & $Git rev-parse --abbrev-ref HEAD
    & $Git merge-base --is-ancestor HEAD "refs/remotes/origin/$branch"
    if ($LASTEXITCODE -ne 0) { throw "Poslednji commit nije push-ovan na origin/$branch" }
    $latestTag = & $Gh release view --repo $Repo --json tagName --jq .tagName
    if ($LASTEXITCODE -eq 0 -and $latestTag) {
        if ([version]$version -le [version]$latestTag.TrimStart('v')) { throw "Verzija $version nije novija od objavljene $latestTag" }
        $codePattern = 'versionCode\s*=?\s*(\d+)'
        $versionCode = [int][regex]::Match($gradle, $codePattern).Groups[1].Value
        $oldGradle = (& $Git show "${latestTag}:android/app/build.gradle.kts") -join "`n"
        $oldCode = [regex]::Match($oldGradle, $codePattern).Groups[1].Value
        if (-not $oldCode) {
            # Tag nije u ovom repozitorijumu: broj se čita iz objavljenog APK-a.
            $oldDir = Join-Path $env:TEMP "prev-$latestTag-$(Split-Path $Repo -Leaf)"
            & $Gh release download $latestTag --repo $Repo --pattern '*.apk' --dir $oldDir --clobber
            $aapt = Get-ChildItem "$env:LOCALAPPDATA\Android\Sdk\build-tools\*\aapt2.exe" | Sort-Object FullName | Select-Object -Last 1
            $oldApk = Get-ChildItem "$oldDir\*.apk" | Select-Object -First 1
            $oldInfo = (& $aapt.FullName dump badging $oldApk.FullName) | Select-Object -First 1
            $oldCode = [regex]::Match($oldInfo, "versionCode='(\d+)'").Groups[1].Value
            Remove-Item $oldDir -Recurse -ErrorAction SilentlyContinue
        }
        if (-not $oldCode) { throw "versionCode za $latestTag nije nađen" }
        if ($versionCode -le [int]$oldCode) { throw "versionCode $versionCode nije veći od objavljenog $oldCode" }
    }
}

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

# Play Protect (..\CLAUDE.md, „Ažuriranje iz aplikacije i Play Protect“).
$aaptCheck = Get-ChildItem "$env:LOCALAPPDATA\Android\Sdk\build-tools\*\aapt2.exe" | Sort-Object FullName | Select-Object -Last 1
$apkInfo = (& $aaptCheck.FullName dump badging $apk) -join "`n"
if ($LASTEXITCODE -ne 0) { throw 'aapt2 ne može da pročita APK' }
$targetSdk = [int][regex]::Match($apkInfo, "targetSdkVersion:'(\d+)'").Groups[1].Value
if ($targetSdk -lt 35) { throw "targetSdk $targetSdk je ispod 35: Android 17 ne ažurira tiho, a Play Protect upozorava" }
if ($apkInfo -match 'application-debuggable') { throw 'APK je debuggable' }
$apkManifest = (& $aaptCheck.FullName dump xmltree --file AndroidManifest.xml $apk) -join "`n"
if ($LASTEXITCODE -ne 0) { throw 'aapt2 ne može da pročita manifest' }
$sensitive = @{ 'READ_SMS' = 'permission.READ_SMS'; 'RECEIVE_SMS' = 'permission.RECEIVE_SMS'
    'NotificationListener' = 'BIND_NOTIFICATION_LISTENER_SERVICE'; 'Accessibility' = 'BIND_ACCESSIBILITY_SERVICE'
    'InstallPackages' = 'permission.REQUEST_INSTALL_PACKAGES' }
$allowedSensitive = @('InstallPackages')
$newSensitive = @($sensitive.Keys | Where-Object { $apkManifest.Contains($sensitive[$_]) -and $_ -notin $allowedSensitive })
if ($newSensitive -and -not $AllowSensitive) { throw "Osetljiva dozvola zbog koje Play Protect blokira: $($newSensitive -join ', ')" }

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
# Kod i objave su u istom repozitorijumu: tag ide prvi, inače ga GitHub napravi sam pa push padne.
& $Git push origin "v$version"
if ($LASTEXITCODE -ne 0) { throw "Tag v$version nije push-ovan" }
& $Gh release create "v$version" $publishedApk --repo $Repo --title "Verzija $version" --notes-file $notesFile
if ($LASTEXITCODE -ne 0) { throw "GitHub release v$version nije napravljen" }

# Provera kao iz aplikacije: releases/latest mora da daje baš ovaj APK.
$checkFile = Join-Path $env:TEMP "check-v$version-$(Split-Path $publishedApk -Leaf)"
$latestUrl = "https://github.com/$Repo/releases/latest/download/$(Split-Path $publishedApk -Leaf)"
$live = $false
foreach ($attempt in 1..10) {
    try {
        Invoke-WebRequest $latestUrl -OutFile $checkFile -UseBasicParsing
        $live = (Get-FileHash $checkFile -Algorithm SHA256).Hash.ToLower() -eq $sha256
    } catch { Write-Host "Provera objave: $($_.Exception.Message)" }
    if ($live) { break }
    Start-Sleep -Seconds 5
}
Remove-Item $checkFile -ErrorAction SilentlyContinue
if (-not $live) { throw "Objava v$version je napravljena, ali $latestUrl ne daje taj APK" }
Write-Host "Objavljeno i provereno: $latestUrl"
