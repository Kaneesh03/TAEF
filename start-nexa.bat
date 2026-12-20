@echo off
setlocal
cd /d "%~dp0"
call gradlew.bat :taef-server:build :taef-simulator:build baselineClasspath
if errorlevel 1 exit /b 1
if /i "%~1"=="--check" set "TAEF_CHECK_DEMO=1"
node scripts/recovery-baseline.mjs 1 1 --nexa
