@echo off
chcp 65001 >nul
cd /d "%~dp0"
set ADB=%~dp0..\_tools\Android\Sdk\platform-tools\adb.exe
set APK=%~dp0out\BGMOverlay-1.5.1.apk

if not exist "%APK%" (
    echo 还没有 APK，先跑 build.bat
    pause
    exit /b 1
)

echo === 已连接的设备 ===
"%ADB%" devices
echo.
echo 手机要先开「开发者选项 → USB 调试」，插上数据线，弹窗点允许。
echo.
"%ADB%" install -r "%APK%"
if errorlevel 1 (
    echo.
    echo 装失败。看上面提示：常见是没授权 USB 调试，或者手机没连上。
) else (
    echo.
    echo 装好了。手机上找「BGM 悬浮播放器」。
    "%ADB%" shell am start -n com.fish.bgmoverlay/.ConfigActivity >nul 2>&1
)
pause
