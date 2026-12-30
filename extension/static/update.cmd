@echo off
setlocal DisableDelayedExpansion
if not exist "%~dp0update.ps1" goto missing
(
    "%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -ExecutionPolicy Bypass -File "%~dp0update.ps1"
    pause
    exit /b
)

:missing
chcp 65001 >nul
echo.
echo ==================================================
echo   업데이트 중단
echo ==================================================
echo.
echo   이유: update.ps1 파일이 없습니다. ZIP 안에서 바로 실행하면 이렇게 됩니다.
echo.
echo   할 일: 압축을 푼 뒤 크롬에 불러온 폴더의 update.cmd를 실행하세요.
echo ==================================================
pause
exit /b 1
