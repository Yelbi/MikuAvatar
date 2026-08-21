# Arranca a Miku en Windows.
#
#   .\miku.ps1              la arranca
#   .\miku.ps1 -Stop        la cierra
#   .\miku.ps1 -Status      dice cómo está
#   .\miku.ps1 -Build       compila la distribución
#   .\miku.ps1 menu         le manda una orden (menu, chat, listen, sing, stop-song,
#                           sit, roam, hush, speak)
param(
    [Parameter(Position = 0)][string]$Command = "",
    [switch]$Stop,
    [switch]$Status,
    [switch]$Build
)

$ErrorActionPreference = "Stop"
$Here = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $Here

$AppDir  = Join-Path $Here "desktop\build\compose\binaries\main\app\Miku"
$Exe     = Join-Path $AppDir "Miku.exe"
$Config  = Join-Path $env:APPDATA "Miku\config.properties"
$Socket  = Join-Path $env:LOCALAPPDATA "Miku\miku-avatar\control.sock"

function Get-Miku { Get-Process -Name "Miku" -ErrorAction SilentlyContinue }

function Send-Command($name) {
    # El mismo socket que en Linux: Windows admite sockets de dominio Unix desde 10
    if (-not (Test-Path $Socket)) { Write-Error "Miku no está corriendo."; return }
    $endpoint = New-Object System.Net.Sockets.UnixDomainSocketEndPoint($Socket)
    $client = New-Object System.Net.Sockets.Socket(
        [System.Net.Sockets.AddressFamily]::Unix,
        [System.Net.Sockets.SocketType]::Stream,
        [System.Net.Sockets.ProtocolType]::Unspecified)
    $client.Connect($endpoint)
    $client.Send([Text.Encoding]::UTF8.GetBytes($name)) | Out-Null
    $client.Close()
}

if ($Stop)   { Get-Miku | Stop-Process; Write-Host "Miku cerrada."; exit }

if ($Status) {
    if (Get-Miku) { Write-Host "Miku está corriendo." } else { Write-Host "Miku no está corriendo." }
    if (Test-Path $Config) { Write-Host "Configuración: $Config" }
    else { Write-Host "Sin configuración: no podrá conversar." }
    exit
}

if ($Build -or -not (Test-Path $Exe)) {
    Write-Host "Compilando (la primera vez tarda)..."
    & .\gradlew.bat :desktop:createDistributable --quiet
}

if ($Command) { Send-Command $Command; exit }

if (Get-Miku) { Write-Host "Miku ya está en pantalla. Usa .\miku.ps1 -Stop para cerrarla."; exit }

if (-not (Test-Path $Config)) {
    Write-Host "Aviso: falta $Config, así que no podrá conversar (sí caminará y hablará sola)."
}

Start-Process -FilePath $Exe -WindowStyle Hidden
Start-Sleep -Seconds 2
if (Get-Miku) { Write-Host "Miku está en pantalla. Clic derecho sobre ella para hablarle." }
else { Write-Error "Arrancó y se cerró enseguida." }
