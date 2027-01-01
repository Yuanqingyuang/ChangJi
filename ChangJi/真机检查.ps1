param(
    [string]$Serial,
    [switch]$Install,
    [switch]$Launch,
    [string]$Apk=(Join-Path $PSScriptRoot 'app\build\outputs\apk\debug\app-debug.apk')
)
$ErrorActionPreference='Stop'
$adb=Join-Path $env:LOCALAPPDATA 'ChangJiDev\sdk\platform-tools\adb.exe'
if(!(Test-Path -LiteralPath $adb)){
    if($env:ANDROID_HOME){$adb=Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'}
    if(!(Test-Path -LiteralPath $adb)){$adb=(Get-Command adb.exe -ErrorAction Stop).Source}
}
$lines=& $adb devices
if($LASTEXITCODE -ne 0){throw '无法读取设备列表，请检查 adb'}
$devices=@($lines|ForEach-Object{if($_ -match '^(\S+)\s+device$'){$Matches[1]}})
if(!$devices.Count){
    if($Launch -or $Install){throw '没有在线且已授权的 Android 设备，未执行安装或启动'}
    Write-Warning '没有在线且已授权的 Android 设备，尚未完成真机验证'
    return
}
if(!$Serial){
    if($devices.Count -ne 1){throw '连接了多台设备，请用 -Serial 指定目标'}
    $Serial=$devices[0]
}
if($Serial -notin $devices){throw '指定设备未授权或不在线'}
function Invoke-ChangJiDevice {
    & $adb -s $Serial @args
    if($LASTEXITCODE -ne 0){throw 'adb 未成功执行，请检查设备和命令输出'}
}
$sdk=[int](Invoke-ChangJiDevice shell getprop ro.build.version.sdk)
$model=Invoke-ChangJiDevice shell getprop ro.product.model
Write-Output "设备 $model  Android API $sdk"
if($sdk -lt 34){throw '场记需要 Android 14 或更新版本'}
$package='cn.changji.studio'
if($Install){
    $path=(Resolve-Path -LiteralPath $Apk).Path
    $hash=(Get-FileHash -Algorithm SHA256 -LiteralPath $path).Hash
    Write-Output "安装包 SHA256 $hash"
    Invoke-ChangJiDevice install -r $path
}
$version=Invoke-ChangJiDevice shell dumpsys package $package | Select-String 'versionName=' | Select-Object -First 1
if(!$version){
    if($Launch){throw '未检测到场记，请先安装 APK'}
    Write-Output '设备已就绪，尚未安装场记'
    return
}
Write-Output $version.Line.Trim()
if($Launch){
    $result=Invoke-ChangJiDevice shell am start -W -n "$package/.MainActivity"
    $result
    if(!($result -match '^Status: ok')){throw '未能确认启动成功'}
    Write-Output '已提交启动并收到系统确认，请另行检查画面、拍摄与导出'
}
