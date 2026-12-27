# Run on your own Windows PC; never commit the generated keystore.
# Requires JDK (keytool) and authenticated GitHub CLI (gh).
$ErrorActionPreference = 'Stop'
$repo = 'geeameal/UniRemote'
$folder = Join-Path $env:USERPROFILE 'UniRemoteSigning'
$keystore = Join-Path $folder 'uniremote-dev.p12'
$alias = 'uniremote-dev'
$certVar = 'UNIREMOTE_DEV_CERT_SHA256'
$keystoreSecret = 'UNIREMOTE_DEV_KEYSTORE_BASE64'
$passwordSecret = 'UNIREMOTE_DEV_KEYSTORE_PASSWORD'

function Assert-NativeSuccess([string]$Action) {
    if ($LASTEXITCODE -ne 0) { throw "$Action failed (exit $LASTEXITCODE)." }
}
function Convert-Secure([Security.SecureString]$Value) {
    $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Value)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr) }
}

Get-Command gh, keytool -ErrorAction Stop | Out-Null
& gh auth status
Assert-NativeSuccess 'GitHub authentication (run gh auth login first)'
$variablesJson = & gh variable list --repo $repo --json name,value
Assert-NativeSuccess 'Reading repository variables'
$secretsJson = & gh secret list --repo $repo --json name
Assert-NativeSuccess 'Reading repository secret names'
$existing = @($variablesJson | ConvertFrom-Json | Where-Object { $_.name -eq $certVar })
$existingSecrets = @($secretsJson | ConvertFrom-Json | Where-Object {
    $_.name -eq $keystoreSecret -or $_.name -eq $passwordSecret
})
if (-not (Test-Path -LiteralPath $keystore) -and ($existing.Count -gt 0 -or $existingSecrets.Count -gt 0)) {
    throw "Signing already configured or partly configured. Restore the original keystore to $keystore; do not create a replacement."
}
$newKey = -not (Test-Path -LiteralPath $keystore)
New-Item -ItemType Directory -Force -Path $folder | Out-Null
$securePassword = Read-Host 'Enter your preview keystore password (12+ printable ASCII characters; keep it safe)' -AsSecureString
$password = Convert-Secure $securePassword
$certFile = Join-Path ([IO.Path]::GetTempPath()) ([Guid]::NewGuid().ToString() + '.der')
try {
    if ($password.Length -lt 12 -or $password -notmatch '^[!-~]+$') {
        throw 'Use at least 12 printable ASCII characters without spaces.'
    }
    if ($newKey) {
        $confirmation = Convert-Secure (Read-Host 'Confirm the new password' -AsSecureString)
        try { if ($confirmation -cne $password) { throw 'Passwords do not match.' } }
        finally { $confirmation = $null }
    }
    $env:UNIREMOTE_LOCAL_KEY_PASSWORD = $password
    if ($newKey) {
        Write-Host 'Creating the permanent development signing key...'
        & keytool -genkeypair -keystore $keystore -storetype PKCS12 -alias $alias -keyalg RSA -keysize 3072 -sigalg SHA256withRSA -validity 15000 -dname 'CN=UniRemote Development, O=Geeameal' -storepass:env UNIREMOTE_LOCAL_KEY_PASSWORD -keypass:env UNIREMOTE_LOCAL_KEY_PASSWORD
        Assert-NativeSuccess 'Creating the keystore'
    }
    & keytool -exportcert -keystore $keystore -storetype PKCS12 -alias $alias -storepass:env UNIREMOTE_LOCAL_KEY_PASSWORD -file $certFile
    Assert-NativeSuccess 'Exporting the public certificate'
    $fingerprint = (Get-FileHash -LiteralPath $certFile -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($existing.Count -gt 0 -and $existing[0].value -cne $fingerprint) {
        throw 'Certificate does not match the existing preview signer. Restore the original keystore.'
    }
    Write-Host "Public certificate SHA-256: $fingerprint"
    Write-Host "Private keystore location: $keystore"
    Write-Host 'Store a secure backup and remember the password.'
    if ((Read-Host "Upload this key as encrypted Actions secrets to $repo? Type YES") -cne 'YES') {
        Write-Host 'Stopped. Your local keystore is retained.'
        return
    }
    # Secret values travel on stdin, not command-line arguments or printed output.
    [Convert]::ToBase64String([IO.File]::ReadAllBytes($keystore)) | & gh secret set $keystoreSecret --repo $repo
    Assert-NativeSuccess 'Saving the encrypted keystore secret'
    $password | & gh secret set $passwordSecret --repo $repo
    Assert-NativeSuccess 'Saving the encrypted password secret'
    if ($existing.Count -eq 0) {
        & gh variable set $certVar --repo $repo --body $fingerprint
        Assert-NativeSuccess 'Saving the public certificate fingerprint'
    }
    Write-Host 'Preview signing configured. Run Android CI on main in GitHub Actions.'
} finally {
    Remove-Item Env:UNIREMOTE_LOCAL_KEY_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $certFile -ErrorAction SilentlyContinue
    $password = $null
    $securePassword.Dispose()
}
