param(
    [string]$Owner = "liu1352183717",
    [string]$Repo = "wuminpy"
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

function Read-PlainSecureString {
    param([securestring]$Secure)

    $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Secure)
    try {
        return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr)
    } finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr)
    }
}

function Invoke-GiteeCheck {
    param(
        [string]$Url
    )

    $safeUrl = $Url -replace 'access_token=[^&]+', 'access_token=***'
    try {
        return Invoke-RestMethod -Method "GET" -Uri $Url
    } catch {
        $status = ""
        $responseText = $_.Exception.Message
        if ($_.Exception.Response) {
            try {
                $status = [int]$_.Exception.Response.StatusCode
                $stream = $_.Exception.Response.GetResponseStream()
                if ($stream) {
                    $reader = New-Object System.IO.StreamReader($stream)
                    $responseText = $reader.ReadToEnd()
                }
            } catch {
                $responseText = $_.Exception.Message
            }
        }

        if (-not [string]::IsNullOrWhiteSpace($responseText)) {
            $responseText = [regex]::Replace($responseText, '<[^>]+>', ' ')
            $responseText = [regex]::Replace($responseText, '\s+', ' ').Trim()
            if ($responseText.Length -gt 500) {
                $responseText = $responseText.Substring(0, 500) + "..."
            }
        }

        throw "Gitee request failed. Url=$safeUrl Status=$status Response=$responseText"
    }
}

$token = $env:GITEE_TOKEN
if ([string]::IsNullOrWhiteSpace($token)) {
    $secureToken = Read-Host "Enter Gitee Token (hidden)" -AsSecureString
    $token = Read-PlainSecureString $secureToken
}

if ([string]::IsNullOrWhiteSpace($token)) {
    throw "Missing Gitee token."
}

$escapedToken = [Uri]::EscapeDataString($token)
$apiBase = "https://gitee.com/api/v5"

Write-Host "Checking Gitee token..."

$user = Invoke-GiteeCheck -Url "$apiBase/user?access_token=$escapedToken"
if ($null -eq $user.id) {
    throw "Token validation failed: user info is missing."
}

Write-Host ("Token OK. User: {0}" -f $user.login)

$repoInfo = Invoke-GiteeCheck -Url "$apiBase/repos/$Owner/${Repo}?access_token=$escapedToken"
if ($null -eq $repoInfo.id) {
    throw "Repository validation failed: repo info is missing."
}

Write-Host ("Repository access OK: {0}/{1}" -f $Owner, $Repo)
Write-Host ("Default branch: {0}" -f $repoInfo.default_branch)

$releases = Invoke-GiteeCheck -Url "$apiBase/repos/$Owner/$Repo/releases?access_token=$escapedToken"
$releaseCount = if ($null -eq $releases) { 0 } else { @($releases).Count }
Write-Host ("Release list OK. Count: {0}" -f $releaseCount)

Write-Host "Validation passed. This script does not create releases or upload APK files."
