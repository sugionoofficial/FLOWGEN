#requires -Version 5.1

<#
.SYNOPSIS
Klaim bonus BIND_PHONE MaxAdz satu kali untuk sesi yang dipakai.

.DESCRIPTION
Jalankan langsung untuk memasukkan header Authorization secara tersembunyi.
Dot-source file ini untuk memakai fungsi dari script PowerShell lain tanpa prompt.
Tidak ada token, sandi, atau cookie yang disimpan di file/log. Tidak ada retry.

.EXAMPLE
.\tools\maxadz-claim.ps1

.EXAMPLE
. .\tools\maxadz-claim.ps1
$hasil = Invoke-MaxAdzBindPhoneClaim -Authorization $auth
#>

function Invoke-MaxAdzBindPhoneClaim {
    [CmdletBinding()]
    param(
        [Parameter(Mandatory = $true)]
        [ValidateNotNullOrEmpty()]
        [string] $Authorization,

        [ValidateNotNullOrEmpty()]
        [string] $Language = 'id',

        [ValidateRange(1, 120)]
        [int] $TimeoutSec = 30
    )

    $authValue = $Authorization.Trim()
    if ([string]::IsNullOrWhiteSpace($authValue)) {
        throw 'Authorization MaxAdz kosong.'
    }
    if ($authValue -match '[\r\n]' -or $authValue.Length -gt 8192) {
        throw 'Nilai Authorization tidak valid.'
    }
    # Terima header lengkap (Bearer/Basic/...) atau token mentah dari caller.
    if ($authValue -notmatch '^[A-Za-z][A-Za-z0-9_-]*\s+') {
        $authValue = "Bearer $authValue"
    }

    $uri = 'https://maxadz.com/api/marketing/activity/BIND_PHONE/click-claim?lang=' + [Uri]::EscapeDataString($Language)
    $headers = @{
        'Authorization'   = $authValue
        'Accept'          = 'application/json'
        'Accept-Language' = if ($Language -eq 'id') { 'id-ID' } else { $Language }
        'X-Region'        = 'GLOBAL'
    }

    try {
        $result = Invoke-RestMethod -Method Post -Uri $uri -Headers $headers -ContentType 'application/json' -TimeoutSec $TimeoutSec -ErrorAction Stop
        if ($null -eq $result) {
            throw 'MaxAdz mengembalikan respons kosong.'
        }
        if ($null -ne $result.success -and $result.success -ne $true) {
            throw 'MaxAdz menolak klaim.'
        }
        if ($null -ne $result.code -and $result.code -ne 0 -and $result.code -ne 200) {
            throw 'MaxAdz mengembalikan kode yang tidak berhasil.'
        }
        return $result
    }
    finally {
        Remove-Variable -Name headers -ErrorAction SilentlyContinue
        Remove-Variable -Name authValue -ErrorAction SilentlyContinue
    }
}

# Saat dot-source, hanya definisi fungsi yang dimuat; tidak ada request otomatis.
if ($MyInvocation.InvocationName -ne '.') {
    $secureAuth = $null
    $auth = $null
    $failed = $false
    try {
        $secureAuth = Read-Host 'Nilai lengkap header Authorization (Bearer ...)' -AsSecureString
        $auth = [System.Net.NetworkCredential]::new('', $secureAuth).Password
        $result = Invoke-MaxAdzBindPhoneClaim -Authorization $auth
        if ($null -ne $result.data -and $result.data.alreadyClaimed -eq $true) {
            Write-Host 'Bonus sudah pernah diklaim; tidak ada bonus baru dari request ini.'
        }
        $result | ConvertTo-Json -Depth 10
    }
    catch {
        $message = $_.Exception.Message
        if ($_.ErrorDetails -and $_.ErrorDetails.Message) {
            try {
                $detail = $_.ErrorDetails.Message | ConvertFrom-Json -ErrorAction Stop
                if ($detail.msg) { $message = [string] $detail.msg }
                elseif ($detail.message) { $message = [string] $detail.message }
            }
            catch { }
        }
        Write-Error $message
        $failed = $true
    }
    finally {
        Remove-Variable -Name auth -ErrorAction SilentlyContinue
        Remove-Variable -Name secureAuth -ErrorAction SilentlyContinue
    }
    if ($failed) { exit 1 }
}
