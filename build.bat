@echo off
chcp 65001 >nul
cd /d "%~dp0"
set PYTHONIOENCODING=utf-8
echo === 构建 BGM 悬浮播放器 ===
echo.
python build.py --clean
if errorlevel 1 (
    echo.
    echo 构建失败，往上翻看报错。
    pause
    exit /b 1
)
echo.
echo 产物：
echo   %~dp0out\BGMOverlay-1.5.3.apk
echo.
pause
