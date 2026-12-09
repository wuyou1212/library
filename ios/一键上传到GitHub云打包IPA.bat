@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0push_to_github_ipa.ps1"
if errorlevel 1 (
    echo.
    pause
)
