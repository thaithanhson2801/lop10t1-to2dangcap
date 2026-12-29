$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

$sourceJar = Join-Path $root "target\sod-discord-bot.jar"
$config = Join-Path $root "proguard-rules.pro"
$tools = Join-Path $root "tools\proguard"

if (-not (Test-Path $sourceJar)) {
    throw "Khong tim thay JAR build: $sourceJar"
}
if (-not (Test-Path $config)) {
    throw "Khong tim thay config ProGuard: $config"
}

$jars = Get-ChildItem -Path $tools -Filter "*.jar" -File
if ($jars.Count -eq 0) {
    throw "Khong tim thay ProGuard trong $tools"
}
$classpath = ($jars | ForEach-Object { $_.FullName }) -join ";"

& java -cp $classpath proguard.ProGuard "@$config"
if ($LASTEXITCODE -ne 0) {
    throw "ProGuard that bai voi exit code $LASTEXITCODE"
}

$obfuscatedJar = Join-Path $root "target\sod-discord-bot-obfuscated.jar"
if (-not (Test-Path $obfuscatedJar)) {
    throw "ProGuard khong tao ra JAR da ma hoa"
}

Move-Item -Path $obfuscatedJar -Destination $sourceJar -Force
Write-Host "Da ma hoa JAR thanh cong: $sourceJar"
