param(
    [ValidateSet("GitHub", "Gitee", "Both")]
    [string]$Target = "GitHub",
    [string]$Owner = "liu1352183717",
    [string]$Repo = "wuminpy",
    [string]$GiteeOwner = "",
    [string]$GiteeRepo = "",
    [string]$GiteeTargetCommitish = "",
    [string]$Version = "",
    [string]$Token = $env:GITHUB_TOKEN,
    [string]$GiteeToken = $env:GITEE_TOKEN,
    [string]$ReleaseNotes = "WuminPy update",
    [string]$ReleaseNotesFile = "",
    [switch]$Draft,
    [switch]$Prerelease,
    [switch]$PrepareOnly,
    [switch]$SkipBuild,
    [switch]$BumpPatchVersion
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$Root = Split-Path -Parent $PSScriptRoot
Set-Location $Root

function Get-NextPatchVersion {
    param([string]$CurrentVersion)

    $clean = $CurrentVersion.Trim()
    if ($clean.StartsWith("v")) {
        $clean = $clean.Substring(1)
    }

    $parts = $clean.Split(".")
    if ($parts.Length -lt 3) {
        throw "versionName must use major.minor.patch format for auto bump, current: $CurrentVersion"
    }

    [int]$major = 0
    [int]$minor = 0
    [int]$patch = 0
    if (-not [int]::TryParse($parts[0], [ref]$major) `
            -or -not [int]::TryParse($parts[1], [ref]$minor) `
            -or -not [int]::TryParse($parts[2], [ref]$patch)) {
        throw "versionName must be numeric major.minor.patch, current: $CurrentVersion"
    }

    $patch += 1
    return "$major.$minor.$patch"
}

function Invoke-GitHubJson {
    param(
        [string]$Method,
        [string]$Url,
        [object]$Body = $null,
        [string]$GitHubToken
    )

    $headers = @{
        Authorization = "Bearer $GitHubToken"
        Accept = "application/vnd.github+json"
        "X-GitHub-Api-Version" = "2022-11-28"
        "User-Agent" = "WuminPy-Release-Publisher"
    }

    if ($null -eq $Body) {
        return Invoke-RestMethod -Method $Method -Uri $Url -Headers $headers
    }

    $json = $Body | ConvertTo-Json -Depth 10
    return Invoke-RestMethod -Method $Method -Uri $Url -Headers $headers -Body $json -ContentType "application/json; charset=utf-8"
}

function Invoke-GiteeJson {
    param(
        [string]$Method,
        [string]$Url,
        [hashtable]$Body = $null
    )

    $safeUrl = $Url -replace 'access_token=[^&]+', 'access_token=***'
    try {
        if ($null -eq $Body) {
            return Invoke-RestMethod -Method $Method -Uri $Url
        }

        return Invoke-RestMethod -Method $Method -Uri $Url -Body $Body -ContentType "application/x-www-form-urlencoded"
    } catch {
        $status = ""
        $responseText = ""
        if ($_.Exception.Response) {
            try {
                $status = [int]$_.Exception.Response.StatusCode
                $stream = $_.Exception.Response.GetResponseStream()
                if ($stream) {
                    $reader = New-Object System.IO.StreamReader($stream)
                    $responseText = $reader.ReadToEnd()
                }
            } catch {
                $responseText = ""
            }
        }

        if (-not [string]::IsNullOrWhiteSpace($responseText)) {
            $responseText = [regex]::Replace($responseText, '<[^>]+>', ' ')
            $responseText = [regex]::Replace($responseText, '\s+', ' ').Trim()
            if ($responseText.Length -gt 500) {
                $responseText = $responseText.Substring(0, 500) + "..."
            }
        } else {
            $responseText = $_.Exception.Message
        }

        throw "Gitee API request failed. Method=$Method Url=$safeUrl Status=$status Response=$responseText"
    }
}

function Publish-GitHubRelease {
    param(
        [string]$GitHubOwner,
        [string]$GitHubRepo,
        [string]$GitHubToken,
        [string]$Tag,
        [string]$AssetName,
        [string]$ApkPath,
        [string]$Notes,
        [bool]$IsDraft,
        [bool]$IsPrerelease
    )

    if ([string]::IsNullOrWhiteSpace($GitHubToken) -and -not [string]::IsNullOrWhiteSpace($env:GH_TOKEN)) {
        $GitHubToken = $env:GH_TOKEN
    }

    if ([string]::IsNullOrWhiteSpace($GitHubToken)) {
        throw "Missing GitHub token. Set `$env:GITHUB_TOKEN first."
    }

    $apiBase = "https://api.github.com/repos/$GitHubOwner/$GitHubRepo"
    $release = $null
    try {
        $release = Invoke-GitHubJson -Method "GET" -Url "$apiBase/releases/tags/$Tag" -GitHubToken $GitHubToken
        Write-Host "GitHub release found: $Tag"
    } catch {
        Write-Host "GitHub release not found, creating: $Tag"
    }

    if ($null -eq $release) {
        $release = Invoke-GitHubJson -Method "POST" -Url "$apiBase/releases" -GitHubToken $GitHubToken -Body @{
            tag_name = $Tag
            name = $Tag
            body = $Notes
            draft = $IsDraft
            prerelease = $IsPrerelease
        }
    } else {
        $release = Invoke-GitHubJson -Method "PATCH" -Url "$apiBase/releases/$($release.id)" -GitHubToken $GitHubToken -Body @{
            name = $Tag
            body = $Notes
            draft = $IsDraft
            prerelease = $IsPrerelease
        }
    }

    foreach ($asset in $release.assets) {
        if ($asset.name -eq $AssetName) {
            Write-Host "Deleting old GitHub asset: $AssetName"
            Invoke-GitHubJson -Method "DELETE" -Url "$apiBase/releases/assets/$($asset.id)" -GitHubToken $GitHubToken | Out-Null
        }
    }

    $uploadUrl = "https://uploads.github.com/repos/$GitHubOwner/$GitHubRepo/releases/$($release.id)/assets?name=$([Uri]::EscapeDataString($AssetName))"
    $uploadHeaders = @{
        Authorization = "Bearer $GitHubToken"
        Accept = "application/vnd.github+json"
        "X-GitHub-Api-Version" = "2022-11-28"
        "User-Agent" = "WuminPy-Release-Publisher"
    }

    Write-Host "Uploading APK to GitHub: $ApkPath"
    Invoke-RestMethod -Method "POST" -Uri $uploadUrl -Headers $uploadHeaders -InFile $ApkPath -ContentType "application/vnd.android.package-archive" | Out-Null

    Write-Host "GitHub release published: $($release.html_url)"
}

function Test-GiteePublishingAccess {
    param(
        [string]$OwnerName,
        [string]$RepoName,
        [string]$AccessToken
    )

    if ([string]::IsNullOrWhiteSpace($AccessToken)) {
        throw "Missing Gitee token. Set `$env:GITEE_TOKEN first."
    }

    $apiBase = "https://gitee.com/api/v5"
    $escapedToken = [Uri]::EscapeDataString($AccessToken)

    Write-Host "Checking Gitee token and repository access..."
    $user = Invoke-GiteeJson -Method "GET" -Url "$apiBase/user?access_token=$escapedToken"
    if ($user -is [string] -or $null -eq $user.id) {
        throw "Gitee token validation failed."
    }

    $repoInfo = Invoke-GiteeJson -Method "GET" -Url "$apiBase/repos/$OwnerName/${RepoName}?access_token=$escapedToken"
    if ($repoInfo -is [string] -or $null -eq $repoInfo.id) {
        throw "Gitee repository access validation failed."
    }

    Write-Host ("Gitee token user: {0}" -f $user.login)
    Write-Host ("Gitee repository access OK: {0}/{1}" -f $OwnerName, $RepoName)
}

function Get-GiteeReleaseByTag {
    param(
        [string]$GiteeOwner,
        [string]$GiteeRepo,
        [string]$GiteeToken,
        [string]$Tag
    )

    $apiBase = "https://gitee.com/api/v5/repos/$GiteeOwner/$GiteeRepo"
    $escapedToken = [Uri]::EscapeDataString($GiteeToken)
    $escapedTag = [Uri]::EscapeDataString($Tag)
    $tagRelease = $null
    try {
        $tagRelease = Invoke-GiteeJson -Method "GET" -Url "$apiBase/releases/tags/${escapedTag}?access_token=$escapedToken"
    } catch {
        $tagRelease = $null
    }

    if ($null -ne $tagRelease -and -not ($tagRelease -is [string]) -and (Get-GiteeReleaseId $tagRelease)) {
        return $tagRelease
    }

    $releases = Invoke-GiteeJson -Method "GET" -Url "$apiBase/releases?access_token=$escapedToken"
    foreach ($release in @($releases)) {
        if ($release -is [string]) {
            continue
        }
        if ($release.tag_name -eq $Tag -or $release.tag -eq $Tag -or $release.name -eq $Tag) {
            return $release
        }
    }

    if ($null -ne $tagRelease -and -not ($tagRelease -is [string])) {
        return $tagRelease
    }

    return $null
}

function Get-GiteeReleaseId {
    param([object]$Release)

    if ($null -eq $Release) {
        return $null
    }
    if ($Release -is [string]) {
        return $null
    }
    if ($Release.id) {
        return $Release.id
    }
    if ($Release.release_id) {
        return $Release.release_id
    }
    if ($Release.number) {
        return $Release.number
    }
    return $null
}

function Initialize-GiteeRepositoryIfEmpty {
    param(
        [string]$OwnerName,
        [string]$RepoName,
        [string]$AccessToken,
        [string]$Branch
    )

    $apiBase = "https://gitee.com/api/v5"
    $readme = @"
# WuminPy

This repository hosts WuminPy release packages.
"@
    $content = [Convert]::ToBase64String([System.Text.Encoding]::UTF8.GetBytes($readme))

    Write-Host "Gitee repository is empty, initializing README.md on branch: $Branch"
    $result = Invoke-GiteeJson -Method "POST" -Url "$apiBase/repos/$OwnerName/$RepoName/contents/README.md" -Body @{
        access_token = $AccessToken
        content = $content
        message = "Initialize repository"
        branch = $Branch
    }

    if ($result -is [string]) {
        throw "Gitee repository initialization failed: $result"
    }
}

function Get-GiteeTargetCommitish {
    param(
        [string]$OwnerName,
        [string]$RepoName,
        [string]$AccessToken,
        [string]$ExplicitTarget
    )

    if (-not [string]::IsNullOrWhiteSpace($ExplicitTarget)) {
        return $ExplicitTarget
    }

    $apiBase = "https://gitee.com/api/v5"
    $escapedToken = [Uri]::EscapeDataString($AccessToken)
    $repoInfo = Invoke-GiteeJson -Method "GET" -Url "$apiBase/repos/$OwnerName/${RepoName}?access_token=$escapedToken"
    if ($repoInfo -is [string]) {
        throw "Gitee repository query failed: $repoInfo"
    }

    $branch = $repoInfo.default_branch
    if ([string]::IsNullOrWhiteSpace($branch)) {
        $branch = "master"
        Initialize-GiteeRepositoryIfEmpty -OwnerName $OwnerName -RepoName $RepoName -AccessToken $AccessToken -Branch $branch
    }

    return $branch
}

function Remove-GiteeAssetIfExists {
    param(
        [string]$OwnerName,
        [string]$RepoName,
        [string]$AccessToken,
        [string]$ReleaseId,
        [string]$AssetName
    )

    if ([string]::IsNullOrWhiteSpace($ReleaseId)) {
        Write-Host "Gitee release id is missing; skip old asset delete."
        return
    }

    $escapedToken = [Uri]::EscapeDataString($AccessToken)
    $assetListUrl = "https://gitee.com/api/v5/repos/$OwnerName/$RepoName/releases/$ReleaseId/attach_files?access_token=$escapedToken&per_page=100"
    $assets = @()
    try {
        $assets = @(Invoke-GiteeJson -Method "GET" -Url $assetListUrl)
    } catch {
        Write-Host "Gitee asset list query failed, upload will continue: $($_.Exception.Message)"
        return
    }

    foreach ($asset in $assets) {
        $names = if ($asset.name) { @($asset.name) } elseif ($asset.filename) { @($asset.filename) } else { @("") }
        $assetIds = @($asset.id)
        $maxCount = [Math]::Max($names.Count, $assetIds.Count)
        for ($index = 0; $index -lt $maxCount; $index++) {
            $name = if ($index -lt $names.Count) { $names[$index] } else { $names[0] }
            if ($name -ne $AssetName) {
                continue
            }

            $assetId = if ($index -lt $assetIds.Count) { $assetIds[$index] } else { $assetIds[0] }
            if ($null -eq $assetId) {
                Write-Host "Gitee old asset found but asset id is missing; skip delete: $AssetName"
                continue
            }

            Write-Host "Deleting old Gitee asset: $AssetName ($assetId)"
            $deleteUrl = "https://gitee.com/api/v5/repos/$OwnerName/$RepoName/releases/$ReleaseId/attach_files/${assetId}?access_token=$escapedToken"
            try {
                Invoke-GiteeJson -Method "DELETE" -Url $deleteUrl | Out-Null
            } catch {
                throw "Gitee old asset delete failed. Stop upload to avoid duplicate APK assets. $($_.Exception.Message)"
            }
        }
    }
}

function Publish-GiteeRelease {
    param(
        [string]$OwnerName,
        [string]$RepoName,
        [string]$AccessToken,
        [string]$Tag,
        [string]$AssetName,
        [string]$ApkPath,
        [string]$Notes,
        [bool]$IsPrerelease,
        [string]$TargetCommitish = ""
    )

    if ([string]::IsNullOrWhiteSpace($AccessToken)) {
        throw "Missing Gitee token. Set `$env:GITEE_TOKEN first."
    }

    $apiBase = "https://gitee.com/api/v5/repos/$OwnerName/$RepoName"
    $release = Get-GiteeReleaseByTag -GiteeOwner $OwnerName -GiteeRepo $RepoName -GiteeToken $AccessToken -Tag $Tag

    if ($null -eq $release) {
        Write-Host "Gitee release not found, creating: $Tag"
        $targetCommitish = Get-GiteeTargetCommitish `
            -OwnerName $OwnerName `
            -RepoName $RepoName `
            -AccessToken $AccessToken `
            -ExplicitTarget $TargetCommitish

        try {
            $release = Invoke-GiteeJson -Method "POST" -Url "$apiBase/releases" -Body @{
                access_token = $AccessToken
                tag_name = $Tag
                name = $Tag
                body = $Notes
                prerelease = if ($IsPrerelease) { "true" } else { "false" }
                target_commitish = $targetCommitish
            }
        } catch {
            throw "Gitee release create failed: $($_.Exception.Message)"
        }
    } else {
        Write-Host "Gitee release found, keeping release metadata and updating APK asset: $Tag"
    }

    $releaseId = Get-GiteeReleaseId $release
    if ($null -eq $releaseId) {
        $propertyNames = ($release.PSObject.Properties.Name -join ", ")
        throw "Gitee release response does not contain release id. Response fields: $propertyNames"
    }

    Remove-GiteeAssetIfExists `
        -OwnerName $OwnerName `
        -RepoName $RepoName `
        -AccessToken $AccessToken `
        -ReleaseId $releaseId `
        -AssetName $AssetName

    $curl = Get-Command "curl.exe" -ErrorAction SilentlyContinue
    if ($null -eq $curl) {
        throw "curl.exe not found. Gitee attachment upload requires curl.exe for multipart form upload."
    }

    Write-Host "Uploading APK to Gitee: $ApkPath"
    $uploadUrl = "$apiBase/releases/$releaseId/attach_files"
    $curlArgs = @(
        "-sS",
        "-X", "POST",
        $uploadUrl,
        "-F", "access_token=$AccessToken",
        "-F", "file=@$ApkPath;filename=$AssetName;type=application/vnd.android.package-archive"
    )
    $uploadResult = & $curl.Source @curlArgs
    if ($LASTEXITCODE -ne 0) {
        throw "Gitee APK upload failed."
    }

    $uploadJson = $null
    try {
        $uploadJson = $uploadResult | ConvertFrom-Json
    } catch {
        throw "Gitee APK upload returned non-JSON response: $uploadResult"
    }

    if ($uploadJson.message -or $uploadJson.error) {
        $message = $uploadJson.message
        if (-not $message) {
            $message = $uploadJson.error
        }
        if ($message -match 'exist|exists') {
            throw ('Gitee APK upload failed because the same asset may already exist. Delete {0} from the Gitee release page and run the script again. Raw response: {1}' -f $AssetName, $uploadResult)
        }
        throw ('Gitee APK upload failed: {0}' -f $uploadResult)
    }

    $releaseUrl = if ($release.html_url) { $release.html_url } else { "https://gitee.com/$OwnerName/$RepoName/releases/tag/$Tag" }
    Write-Host "Gitee release published: $releaseUrl"
}

if ([string]::IsNullOrWhiteSpace($Version)) {
    $buildFile = Join-Path $Root "app/build.gradle.kts"
    $match = Select-String -LiteralPath $buildFile -Pattern 'versionName\s*=\s*"([^"]+)"' | Select-Object -First 1
    if ($null -eq $match) {
        throw "Cannot read versionName from app/build.gradle.kts"
    }
    $Version = $match.Matches[0].Groups[1].Value

    if ($BumpPatchVersion) {
        $Version = Get-NextPatchVersion $Version
        $buildText = Get-Content -LiteralPath $buildFile -Raw -Encoding UTF8
        $buildText = [regex]::Replace($buildText, 'versionName\s*=\s*"([^"]+)"', "versionName = `"$Version`"", 1)
        Set-Content -LiteralPath $buildFile -Value $buildText -NoNewline -Encoding UTF8
        Write-Host "Bumped versionName to $Version"
    }
} elseif ($BumpPatchVersion) {
    throw "Do not use -Version and -BumpPatchVersion together."
}

if (-not [string]::IsNullOrWhiteSpace($ReleaseNotesFile)) {
    $notesPath = if ([System.IO.Path]::IsPathRooted($ReleaseNotesFile)) {
        $ReleaseNotesFile
    } else {
        Join-Path $Root $ReleaseNotesFile
    }
    if (-not (Test-Path -LiteralPath $notesPath)) {
        throw "Release notes file not found: $notesPath"
    }
    $ReleaseNotes = Get-Content -LiteralPath $notesPath -Raw -Encoding UTF8
}

$Tag = if ($Version.StartsWith("v")) { $Version } else { "v$Version" }
$AssetName = "wuminpy-$Tag.apk"
$ReleaseDir = Join-Path $Root "releases"
$ReleaseApk = Join-Path $Root "app/build/outputs/apk/release/app-release.apk"
$FallbackUnsignedApk = Join-Path $Root "app/build/outputs/apk/release/app-release-unsigned.apk"
$OutApk = Join-Path $ReleaseDir $AssetName

if ([string]::IsNullOrWhiteSpace($GiteeOwner)) {
    $GiteeOwner = $Owner
}

if ([string]::IsNullOrWhiteSpace($GiteeRepo)) {
    $GiteeRepo = $Repo
}

if (-not $PrepareOnly -and ($Target -eq "Gitee" -or $Target -eq "Both")) {
    Test-GiteePublishingAccess -OwnerName $GiteeOwner -RepoName $GiteeRepo -AccessToken $GiteeToken
}

if (-not $SkipBuild) {
    & (Join-Path $Root "gradlew.bat") ":app:assembleRelease" "--console=plain"
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle release build failed"
    }
}

if (-not (Test-Path -LiteralPath $ReleaseApk)) {
    if (Test-Path -LiteralPath $FallbackUnsignedApk) {
        throw "Only unsigned APK was found: $FallbackUnsignedApk. Check release signingConfig and local.properties signing values."
    }
    throw "Release APK not found: $ReleaseApk"
}

New-Item -ItemType Directory -Force -Path $ReleaseDir | Out-Null
Copy-Item -LiteralPath $ReleaseApk -Destination $OutApk -Force

if ($PrepareOnly) {
    Write-Host "Prepared APK: $OutApk"
    return
}

if ($Target -eq "GitHub" -or $Target -eq "Both") {
    Publish-GitHubRelease `
        -GitHubOwner $Owner `
        -GitHubRepo $Repo `
        -GitHubToken $Token `
        -Tag $Tag `
        -AssetName $AssetName `
        -ApkPath $OutApk `
        -Notes $ReleaseNotes `
        -IsDraft ([bool]$Draft) `
        -IsPrerelease ([bool]$Prerelease)
}

if ($Target -eq "Gitee" -or $Target -eq "Both") {
    if ($Draft) {
        Write-Host "Gitee API does not support GitHub-style draft releases; publishing as normal release."
    }

    Publish-GiteeRelease `
        -OwnerName $GiteeOwner `
        -RepoName $GiteeRepo `
        -AccessToken $GiteeToken `
        -Tag $Tag `
        -AssetName $AssetName `
        -ApkPath $OutApk `
        -Notes $ReleaseNotes `
        -IsPrerelease ([bool]$Prerelease) `
        -TargetCommitish $GiteeTargetCommitish
}

Write-Host "APK: $OutApk"
