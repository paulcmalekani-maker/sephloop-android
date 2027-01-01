$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"

$FunctionUrl = "https://kxodccihnrpokxncoifl.supabase.co/functions/v1/platform-video-upload"
$AllowedExtensions = @(".mp4", ".mov", ".webm")

Write-Host ""
Write-Host "SEPHLOOP OFFICIAL VIDEO UPLOADER" -ForegroundColor Cyan
Write-Host "Uploads videos to the official @sephloop profile."
Write-Host "The administrator token is used only in this PowerShell session."
Write-Host ""

$Folder = Read-Host "Enter the folder path containing your 10 videos"
if (-not (Test-Path -LiteralPath $Folder -PathType Container)) {
    throw "That folder does not exist."
}

$Files = @(Get-ChildItem -LiteralPath $Folder -File |
    Where-Object { $AllowedExtensions -contains $_.Extension.ToLowerInvariant() } |
    Sort-Object Name)

if ($Files.Count -eq 0) {
    throw "No MP4, MOV or WEBM videos were found in that folder."
}
if ($Files.Count -gt 10) {
    Write-Host "Found $($Files.Count) videos. This uploader is limited to the first 10, sorted by filename."
    $Continue = Read-Host "Continue with the first 10? (Y/N)"
    if ($Continue -notin @("Y", "y")) { exit }
    $Files = @($Files | Select-Object -First 10)
}

if ($Files.Count -gt 1) {
    Write-Host ""
    $TestOnly = Read-Host "Run a safe test with only the first video before uploading the rest? (Y/N)"
    if ($TestOnly -in @("Y", "y")) {
        $Files = @($Files | Select-Object -First 1)
        Write-Host "Test mode: only the first video will be uploaded."
    }
}

Write-Host ""
Write-Host "Selected $($Files.Count) video(s):"
$Files | ForEach-Object { Write-Host (" - " + $_.Name) }
Write-Host ""

$SecureToken = Read-Host "Paste your SEPHLOOP_PLATFORM_ADMIN_TOKEN" -AsSecureString
$TokenPointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($SecureToken)
$AdminToken = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($TokenPointer)
[Runtime.InteropServices.Marshal]::ZeroFreeBSTR($TokenPointer)
$Headers = @{ "x-sephloop-admin-token" = $AdminToken }

$Ffprobe = Get-Command ffprobe -ErrorAction SilentlyContinue
$Results = @()

try {
    $Index = 0
    foreach ($File in $Files) {
        $Index++
        Write-Host ""
        Write-Host "[$Index/$($Files.Count)] $($File.Name)" -ForegroundColor Cyan

        switch ($File.Extension.ToLowerInvariant()) {
            ".mp4"  { $Mime = "video/mp4" }
            ".mov"  { $Mime = "video/quicktime" }
            ".webm" { $Mime = "video/webm" }
            default { throw "Unsupported video format: $($File.Extension)" }
        }

        $Duration = $null
        if ($Ffprobe) {
            try {
                $DurationText = (& $Ffprobe.Source -v error -show_entries format=duration -of default=noprint_wrappers=1:nokey=1 $File.FullName 2>$null | Select-Object -First 1)
                $ParsedDuration = 0.0
                if ([double]::TryParse([string]$DurationText, [Globalization.NumberStyles]::Float, [Globalization.CultureInfo]::InvariantCulture, [ref]$ParsedDuration) -and $ParsedDuration -gt 0) {
                    $Duration = [math]::Round($ParsedDuration, 2)
                }
            } catch {
                $Duration = $null
            }
        }

        while (-not $Duration -or $Duration -le 0 -or $Duration -gt 600) {
            $DurationInput = Read-Host "Enter video duration in seconds (maximum 600)"
            $ParsedDuration = 0.0
            if ([double]::TryParse($DurationInput, [Globalization.NumberStyles]::Float, [Globalization.CultureInfo]::InvariantCulture, [ref]$ParsedDuration) -and $ParsedDuration -gt 0 -and $ParsedDuration -le 600) {
                $Duration = $ParsedDuration
            } else {
                Write-Host "Enter a valid duration greater than 0 and no more than 600 seconds." -ForegroundColor Yellow
            }
        }

        $Caption = Read-Host "Caption (press Enter to use the filename)"
        if ([string]::IsNullOrWhiteSpace($Caption)) {
            $Caption = [IO.Path]::GetFileNameWithoutExtension($File.Name)
        }

        $CreateBody = @{
            action = "create_upload"
            file_size_bytes = [long]$File.Length
            duration_seconds = [double]$Duration
            mime_type = $Mime
            caption = $Caption
        } | ConvertTo-Json -Depth 5

        Write-Host "Requesting secure upload link..."
        try {
            $UploadInfo = Invoke-RestMethod -Uri $FunctionUrl -Method Post -Headers $Headers -ContentType "application/json" -Body $CreateBody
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
                } catch {
                    $ServerMessage = $null
                }
            }
            if ([string]::IsNullOrWhiteSpace($ServerMessage)) {
                $ServerMessage = $_.Exception.Message
            }
            Write-Host "Upload-link request failed:" -ForegroundColor Red
            Write-Host $ServerMessage -ForegroundColor Yellow
            throw "Stopped before uploading $($File.Name). No video file was sent."
        }

        if (-not $UploadInfo.upload_url -or -not $UploadInfo.video_id) {
            throw "The server did not return an upload link for $($File.Name)."
        }

        Write-Host "Uploading video file..."
        $PutResult = Invoke-WebRequest -Uri $UploadInfo.upload_url -Method Put -InFile $File.FullName -ContentType $Mime -UseBasicParsing
        if ($PutResult.StatusCode -lt 200 -or $PutResult.StatusCode -ge 300) {
            throw "The storage server rejected $($File.Name) with HTTP $($PutResult.StatusCode)."
        }

        Write-Host "Confirming upload and starting processing..."
        $CompleteBody = @{
            action = "complete_upload"
            video_id = $UploadInfo.video_id
        } | ConvertTo-Json -Depth 5
        $Complete = Invoke-RestMethod -Uri $FunctionUrl -Method Post -Headers $Headers -ContentType "application/json" -Body $CompleteBody

        $Results += [pscustomobject]@{
            File = $File.Name
            VideoId = $UploadInfo.video_id
            Status = $Complete.status
        }
        Write-Host "Uploaded successfully. Processing has started." -ForegroundColor Green
    }

    Write-Host ""
    Write-Host "UPLOAD SUBMISSIONS COMPLETE" -ForegroundColor Green
    $Results | Format-Table -AutoSize
    Write-Host "Videos may take a little while to finish processing before appearing in the feed."
}
finally {
    $Headers.Clear()
    $AdminToken = $null
    $SecureToken = $null
    [GC]::Collect()
    [GC]::WaitForPendingFinalizers()
}
