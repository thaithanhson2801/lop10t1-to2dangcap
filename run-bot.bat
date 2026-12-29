@echo off
setlocal
chcp 65001 >nul
cd /d "%~dp0"

where java >nul 2>nul
if errorlevel 1 (
    echo [LOI] Khong tim thay Java. Hay cai JDK 17 va them vao PATH.
    pause
    exit /b 1
)

if not defined DISCORD_TOKEN if not exist ".env" (
    echo [CANH BAO] Chua co DISCORD_TOKEN hoac file .env.
    echo Tạo .env tu .env.example roi điền token moi, hoac dat bien moi truong DISCORD_TOKEN.
)

echo Dang build bot...
if exist "%~dp0apache-maven-3.10.3\bin\mvn.cmd" (
    call "%~dp0apache-maven-3.10.3\bin\mvn.cmd" clean package
) else (
    where mvn >nul 2>nul
    if errorlevel 1 (
        echo [LOI] Khong tim thay Maven. Dat thu muc Maven canh file nay hoac them Maven vao PATH.
        pause
        exit /b 1
    )
    call mvn clean package
)
if errorlevel 1 (
    echo [LOI] Build that bai. Kiem tra thong bao loi o tren.
    pause
    exit /b 1
)

if /i "%OBFUSCATE_BOT%"=="1" (
    echo Dang ma hoa code bot...
    powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0obfuscate.ps1"
    if errorlevel 1 (
        echo [LOI] Ma hoa JAR that bai.
        pause
        exit /b 1
    )
)

echo Dang khoi dong bot...
java -jar "target\sod-discord-bot.jar"
if errorlevel 1 (
    echo Bot da dung voi loi. Kiem tra thong bao o tren.
    pause
    exit /b 1
)

endlocal
