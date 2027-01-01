$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"

$FunctionUrl = "https://kxodccihnrpokxncoifl.supabase.co/functions/v1/platform-video-upload-native"
$AllowedExtensions = @(".mp4", ".mov", ".webm")

function Invoke-PlatformApi {
    param([hashtable]$Payload, [hashtable]$Headers)
    $Body = $Payload | ConvertTo-Json -Depth 6
    try {
        $Response = Invoke-WebRequest -Uri $FunctionUrl -Method Post -Headers $Headers -ContentType "application/json" -Body $Body -UseBasicParsing
        return ($Response.Content | ConvertFrom-Json)
    } catch {
        $ServerMessage = $_.ErrorDetails.Message
        if ([string]::IsNullOrWhiteSpace($ServerMessage) -and $_.Exception.Response) {
            try {
                $ResponseStream = $_.Exception.Response.GetResponseStream()
                if ($ResponseStream) {
                    $Reader = New-Object System.IO.StreamReader($ResponseStream)
                    try { $ServerMessage = $Reader.ReadToEnd() }
                    finally { $Reader.Dispose() }
                }
            } catch { $ServerMessage = $null }
        }
        if ([string]::IsNullOrWhiteSpace($ServerMessage)) { $ServerMessage = $_.Exception.Message }
        throw $ServerMessage
    }
}

Write-Host ""
Write-Host "SEPHLOOP OFFICIAL VIDEO UPLOADER - DIRECT B2" -ForegroundColor Cyan
Write-Host "Uploads directly from this computer to the private Backblaze B2 bucket."
Write-Host "The admin token and short-lived B2 upload token stay in this PowerShell session."
Write-Host ""

$Folder = Read-Host "Enter the folder path containing your videos"
if (-not (Test-Path -LiteralPath $Folder -PathType Container)) { throw "That folder does not exist." }

$Files = @(Get-ChildItem -LiteralPath $Folder -File |
    Where-Object { $AllowedExtensions -contains $_.Extension.ToLowerInvariant() } |
    Sort-Object Name)
if ($Files.Count -eq 0) { throw "No MP4, MOV or WEBM videos were found." }
if ($Files.Count -gt 10) {
    Write-Host "Found $($Files.Count) videos. This uploader is limited to the first 10, sorted by filename."
    $Continue = Read-Host "Continue with the first 10? (Y/N)"
    if ($Continue -notin @("Y", "y")) { exit }
    $Files = @($Files | Select-Object -First 10)
}
if ($Files.Count -gt 1) {
    $TestOnly = Read-Host "Run a safe test with only the first video? (Y/N)"
    if ($TestOnly -in @("Y", "y")) {
        $Files = @($Files | Select-Object -First 1)
        Write-Host "Test mode: only the first video will be uploaded."
    }
}

Write-Host ""
Write-Host "Selected $($Files.Count) video(s):"
$Files | ForEach-Object { Write-Host (" - " + $_.Name) }

$SecureToken = Read-Host "Paste your SEPHLOOP_PLATFORM_ADMIN_TOKEN" -AsSecureString
$TokenPointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($SecureToken)
$AdminToken = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($TokenPointer)
[Runtime.InteropServices.Marshal]::ZeroFreeBSTR($TokenPointer)
$Headers = @{ "x-sephloop-admin-token" = $AdminToken }

try {
    Write-Host ""
    Write-Host "Checking direct Backblaze B2 access..."
    try {
        $Check = Invoke-PlatformApi -Payload @{ action = "check_b2" } -Headers $Headers
    } catch {
        Write-Host "B2 readiness check failed:" -ForegroundColor Red
        Write-Host $_.Exception.Message -ForegroundColor Yellow
        throw "Stopped before creating any video records or uploading files."
    }
    if (-not $Check.ready) { throw "Backblaze B2 is not ready for direct upload." }
    Write-Host "B2 is ready. Bucket: $($Check.bucket)" -ForegroundColor Green

    $Ffprobe = Get-Command ffprobe -ErrorAction SilentlyContinue
    $Results = @()
    $Index = 0

    foreach ($File in $Files) {
        $Index++
        Write-Host ""
        Write-Host "[$Index/$($Files.Count)] $($File.Name)" -ForegroundColor Cyan

        switch ($File.Extension.ToLowerInvariant()) {
            ".mp4"  { $Mime = "video/mp4" }
            ".mov"  { $Mime = "video/quicktime" }
            ".webm" { $Mime = "video/webm" }
        }

        $Duration = $null
        if ($Ffprobe) {
            try {
                $DurationText = (& $Ffprobe.Source -v error -show_entries format=duration -of default=noprint_wrappers=1:nokey=1 $File.FullName 2>$null | Select-Object -First 1)
                $ParsedDuration = 0.0
                if ([double]::TryParse([string]$DurationText, [Globalization.NumberStyles]::Float, [Globalization.CultureInfo]::InvariantCulture, [ref]$ParsedDuration) -and $ParsedDuration -gt 0) {
                    $Duration = [math]::Round($ParsedDuration, 2)
                }
            } catch { $Duration = $null }
        }
        while (-not $Duration -or $Duration -le 0 -or $Duration -gt 600) {
            $DurationInput = Read-Host "Enter video duration in seconds (maximum 600)"
            $ParsedDuration = 0.0
            if ([double]::TryParse($DurationInput, [Globalization.NumberStyles]::Float, [Globalization.CultureInfo]::InvariantCulture, [ref]$ParsedDuration) -and $ParsedDuration -gt 0 -and $ParsedDuration -le 600) {
                $Duration = $ParsedDuration
            } else { Write-Host "Enter a valid duration greater than 0 and no more than 600." -ForegroundColor Yellow }
        }

        $Caption = Read-Host "Caption (press Enter to use the filename)"
        if ([string]::IsNullOrWhiteSpace($Caption)) { $Caption = [IO.Path]::GetFileNameWithoutExtension($File.Name) }

        $Create = Invoke-PlatformApi -Payload @{
            action = "create_upload"
            file_size_bytes = [long]$File.Length
            duration_seconds = [double]$Duration
            mime_type = $Mime
            caption = $Caption
        } -Headers $Headers

        if (-not $Create.upload_url -or -not $Create.upload_auth_token -or -not $Create.video_id -or -not $Create.storage_key) {
            throw "The server did not return complete direct-upload details for $($File.Name)."
        }

        $Sha1 = (Get-FileHash -LiteralPath $File.FullName -Algorithm SHA1).Hash.ToLowerInvariant()
        $EncodedName = [Uri]::EscapeDataString([string]$Create.storage_key)
        $B2Headers = @{
            "Authorization" = [string]$Create.upload_auth_token
            "X-Bz-File-Name" = $EncodedName
            "X-Bz-Content-Sha1" = $Sha1
        }

        Write-Host "Uploading directly to private Backblaze B2..."
        try {
            $B2Response = Invoke-WebRequest -Uri $Create.upload_url -Method Post -Headers $B2Headers -InFile $File.FullName -ContentType $Mime -UseBasicParsing
            $UploadedObject = $B2Response.Content | ConvertFrom-Json
        } catch {
            $UploadError = $_.ErrorDetails.Message
            if ([string]::IsNullOrWhiteSpace($UploadError)) { $UploadError = $_.Exception.Message }
            throw "B2 upload failed for $($File.Name): $UploadError"
        }
        if (-not $UploadedObject.fileId) { throw "Backblaze did not return a file ID for $($File.Name)." }

        Write-Host "Verifying the B2 object and registering it for video processing..."
        $Complete = Invoke-PlatformApi -Payload @{
            action = "complete_upload"
            video_id = $Create.video_id
            file_id = $UploadedObject.fileId
        } -Headers $Headers

        $Results += [pscustomobject]@{
            File = $File.Name
            VideoId = $Create.video_id
            Status = $Complete.status
        }
        Write-Host "Uploaded and registered successfully. Processing has started." -ForegroundColor Green
    }

    Write-Host ""
    Write-Host "UPLOAD SUBMISSIONS COMPLETE" -ForegroundColor Green
    $Results | Format-Table -AutoSize
    Write-Host "Check the official @sephloop profile after processing finishes."
}
finally {
    $Headers.Clear()
    $B2Headers = $null
    $AdminToken = $null
    $SecureToken = $null
    [GC]::Collect()
    [GC]::WaitForPendingFinalizers()
}
