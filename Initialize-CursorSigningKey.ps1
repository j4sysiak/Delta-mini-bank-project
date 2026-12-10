$ErrorActionPreference = 'Stop'

$name = 'BANK_CURSOR_SIGNING_KEY'
$key = [Environment]::GetEnvironmentVariable($name, 'Process')

if ([string]::IsNullOrWhiteSpace($key)) {
    $key = [Environment]::GetEnvironmentVariable($name, 'User')
}
if ([string]::IsNullOrWhiteSpace($key)) {
    $key = [Environment]::GetEnvironmentVariable($name, 'Machine')
}

$generated = [string]::IsNullOrWhiteSpace($key)
if ($generated) {
    $bytes = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $rng.GetBytes($bytes)
    } finally {
        $rng.Dispose()
    }
    $key = [Convert]::ToBase64String($bytes)
}

if ($key -match '\s') {
    throw 'BANK_CURSOR_SIGNING_KEY nie moze zawierac bialych znakow. Nie zmieniono klucza.'
}
try {
    $keyLength = [Convert]::FromBase64String($key).Length
} catch [FormatException] {
    throw 'BANK_CURSOR_SIGNING_KEY nie jest poprawnym Base64. Nie zmieniono klucza.'
}
if ($keyLength -lt 32) {
    throw 'BANK_CURSOR_SIGNING_KEY musi zawierac co najmniej 32 bajty po dekodowaniu. Nie zmieniono klucza.'
}

[Environment]::SetEnvironmentVariable($name, $key, 'Process')

if ($generated) {
    Write-Host 'Wygenerowano klucz i ustawiono go dla biezacego procesu PowerShell.'
} else {
    Write-Host 'Ustawiono istniejacy klucz dla biezacego procesu PowerShell bez zmiany jego wartosci.'
}
Write-Host 'Skrypt nie zapisuje klucza na stale w zmiennych uzytkownika Windows i nie wyswietla jego wartosci.'
