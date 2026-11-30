@echo off
setlocal EnableDelayedExpansion
title MealBooker - Install Release APK to Physical Phone

cd /d "%~dp0"

set "APP_PACKAGE=com.mealbooker.app"
set "GRADLE_CMD=gradlew.bat"
if not exist "gradlew.bat" set "GRADLE_CMD=C:\Users\Mouaadh\.gradle\wrapper\dists\gradle-8.10.2-bin\a04bxjujx95o3nb99gddekhwo\gradle-8.10.2\bin\gradle.bat"

echo ============================================
echo   MealBooker - Physical Phone Release Installer
echo ============================================
echo.
echo   [1] Install latest Release APK (default)
echo   [2] Build Release APK and Install
echo.
set "MODE=1"
set /p "MODE=Select an option [1]: "
echo.

set "APK_PATH=%CD%\app\build\outputs\apk\release\app-release.apk"

if "%MODE%"=="2" (
    echo [*] Building Release APK...
    call "%GRADLE_CMD%" assembleRelease
    if errorlevel 1 (
        echo [X] Release build failed.
        pause
        exit /b 1
    )
    echo.
)

if not exist "%APK_PATH%" (
    echo [!] Release APK not found at: %APK_PATH%
    echo     Building Release APK first...
    call "%GRADLE_CMD%" assembleRelease
    if errorlevel 1 (
        echo [X] Release build failed.
        pause
        exit /b 1
    )
    echo.
)

echo [*] Release APK: %APK_PATH%
echo.

:: Look for a physical USB device first (excludes emulators and 127.0.0.1)
set "TARGET_SERIAL="
for /f "delims=" %%S in ('powershell -NoProfile -Command "adb devices | Select-String -Pattern '^([^\s]+)\s+device$' | ForEach-Object { $_.Matches[0].Groups[1].Value } | Where-Object { $_ -notmatch '^emulator-' -and $_ -notmatch '^127\.0\.0\.1:' -and $_ -notmatch '^localhost:' -and $_ -notmatch ':' } | Select-Object -First 1"') do (
    set "TARGET_SERIAL=%%S"
)

if not "%TARGET_SERIAL%"=="" (
    echo [+] Found physical USB device: %TARGET_SERIAL%
    goto :install_apk
)

:: USB not found -> Look for already-connected physical Wireless Debugging device
echo [*] No USB physical phone found. Checking Wireless Debugging...
for /f "delims=" %%S in ('powershell -NoProfile -Command "adb devices | Select-String -Pattern '^([^\s]+)\s+device$' | ForEach-Object { $_.Matches[0].Groups[1].Value } | Where-Object { $_ -notmatch '^emulator-' -and $_ -notmatch '^127\.0\.0\.1:' -and $_ -notmatch '^localhost:' -and ($_ -match ':' -or $_ -match '_adb-tls-connect') } | Select-Object -First 1"') do (
    set "TARGET_SERIAL=%%S"
)

if not "%TARGET_SERIAL%"=="" (
    echo [+] Found connected wireless physical device: %TARGET_SERIAL%
    goto :install_apk
)

:: Try auto-discovering paired Wireless Debugging via mDNS
echo [*] Scanning mDNS for paired Wireless Debugging phone...
for /f "delims=" %%A in ('powershell -NoProfile -Command "adb mdns services | Select-String -Pattern '(\d+\.\d+\.\d+\.\d+:\d+)' | ForEach-Object { $_.Matches[0].Groups[1].Value } | Where-Object { $_ -notmatch '^127\.0\.0\.1:' } | Select-Object -First 1"') do (
    echo [*] Connecting to %%A ...
    adb connect %%A
    set "TARGET_SERIAL=%%A"
)

if not "%TARGET_SERIAL%"=="" (
    timeout /t 1 /nobreak >nul
    goto :install_apk
)

:: Manual IP:PORT fallback if mDNS didn't auto-discover
echo [!] No paired wireless phone detected automatically.
set /p "WIRELESS_ADDR=Enter phone Wireless Debugging IP:PORT (e.g. 192.168.1.42:38123): "
if "%WIRELESS_ADDR%"=="" (
    echo [X] Cancelled.
    pause
    exit /b 1
)
adb connect %WIRELESS_ADDR%
set "TARGET_SERIAL=%WIRELESS_ADDR%"

:install_apk
echo.
echo [*] Installing Release APK onto physical device [%TARGET_SERIAL%]...
adb -s "%TARGET_SERIAL%" install -r "%APK_PATH%"
if errorlevel 1 (
    echo.
    echo [X] Installation failed! Make sure USB/Wireless Debugging is authorized on your phone.
    pause
    exit /b 1
)

echo.
echo [+] Successfully installed! Launching MealBooker...
adb -s "%TARGET_SERIAL%" shell am start -n %APP_PACKAGE%/.MainActivity
echo.
pause
