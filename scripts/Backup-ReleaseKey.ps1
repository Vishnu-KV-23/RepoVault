# Export the original key under a new, portable password.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$Destination)

$ErrorActionPreference = 'Stop'
$directory = Join-Path $env:LOCALAPPDATA 'RepoVault\Signing'
$source = Join-Path $directory 'repovault-release.p12'
$target = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Destination)
if (Test-Path -LiteralPath $target) { throw 'Choose a new backup path. The destination already exists.' }
if ([IO.Path]::GetExtension($target) -ne '.p12') { throw 'Use a .p12 extension for the backup.' }

$keytool = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\keytool.exe' }
           else { Join-Path $PSScriptRoot '..\.tools\java\bin\keytool.exe' }
if (!(Test-Path -LiteralPath $keytool)) { throw 'Set JAVA_HOME to your JDK directory.' }

$secret = Get-Content -LiteralPath (Join-Path $directory 'password.dpapi') | ConvertTo-SecureString
try {
    $password = Read-Host 'New backup password (at least 16 printable ASCII characters)' -AsSecureString
    if ($password.Length -lt 16) { throw 'Choose a longer password.' }
    $confirmation = Read-Host 'Confirm backup password' -AsSecureString
    $env:REPOVAULT_BACKUP_DEST_PASS = [System.Net.NetworkCredential]::new('', $password).Password
    if ($env:REPOVAULT_BACKUP_DEST_PASS -match '[^ -~]') {
        throw 'Use printable ASCII for JDK PKCS12 password compatibility.'
    }
    if ($env:REPOVAULT_BACKUP_DEST_PASS -cne [System.Net.NetworkCredential]::new('', $confirmation).Password) {
        throw 'Passwords do not match.'
    }
    $env:REPOVAULT_BACKUP_SOURCE_PASS = [System.Net.NetworkCredential]::new('', $secret).Password
    & $keytool -importkeystore -srckeystore $source -srcstoretype PKCS12 -srcalias repovault-release `
        -srcstorepass:env REPOVAULT_BACKUP_SOURCE_PASS -destkeystore $target -deststoretype PKCS12 `
        -deststorepass:env REPOVAULT_BACKUP_DEST_PASS -destkeypass:env REPOVAULT_BACKUP_DEST_PASS
    if ($LASTEXITCODE -ne 0 -or !(Test-Path -LiteralPath $target)) { throw 'Backup failed.' }
    Write-Host "Saved the encrypted backup to $target"
} finally {
    Remove-Item Env:REPOVAULT_BACKUP_SOURCE_PASS -ErrorAction SilentlyContinue
    Remove-Item Env:REPOVAULT_BACKUP_DEST_PASS -ErrorAction SilentlyContinue
    if ($password) { $password.Dispose() }
    if ($confirmation) { $confirmation.Dispose() }
    $secret.Dispose()
}
