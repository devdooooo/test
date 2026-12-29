@echo off
setlocal DisableDelayedExpansion
(
    "%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -ExecutionPolicy Bypass -File "%~dp0update.ps1"
    pause
    exit /b
)
