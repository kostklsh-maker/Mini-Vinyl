@echo off
rem ClaudeClock: установка помощника на Windows с автозапуском (без окна, в фоне).
chcp 65001 >nul
cd /d "%~dp0"

where pythonw >nul 2>nul
if errorlevel 1 (
  echo Нужен Python 3. Установите командой:  winget install Python.Python.3.12
  echo затем закройте и снова откройте это окно.
  pause
  exit /b 1
)

if not exist "%USERPROFILE%\.claude\.credentials.json" (
  echo Не найден вход в Claude Code. Выполните в терминале:  claude auth login
  pause
  exit /b 1
)

echo Адрес часов виден на экране при долгом касании кнопки (2 секунды).
set /p CLOCK=IP часов (Enter — найти автоматически):
if "%CLOCK%"=="" (
  python claude_clock.py --find || (pause & exit /b 1)
) else (
  python claude_clock.py --clock %CLOCK% --once || (pause & exit /b 1)
)

powershell -NoProfile -ExecutionPolicy Bypass -Command ^
  "$w = New-Object -ComObject WScript.Shell;" ^
  "$s = $w.CreateShortcut([Environment]::GetFolderPath('Startup') + '\ClaudeClock.lnk');" ^
  "$s.TargetPath = (Get-Command pythonw).Source;" ^
  "$s.Arguments = '\"%~dp0claude_clock.py\"';" ^
  "$s.WorkingDirectory = '%~dp0';" ^
  "$s.Save()"

start "" pythonw "%~dp0claude_clock.py"
echo.
echo Готово. Помощник работает в фоне и сам запустится после перезагрузки.
echo Журнал: %LOCALAPPDATA%\ClaudeClock\log.txt
echo Удалить: uninstall_windows.bat
pause
