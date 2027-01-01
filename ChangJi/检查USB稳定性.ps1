param(
    [ValidateRange(5,600)][int]$Seconds=30,
    [ValidateRange(1,65535)][int]$Port=5037,
    [string]$Model='NTH_AN00',
    [ValidatePattern('^[A-Fa-f0-9]{4}$')][string]$Vendor='339B'
)
$adb=Join-Path $env:LOCALAPPDATA 'ChangJiDev\sdk\platform-tools\adb.exe'
if(!(Test-Path -LiteralPath $adb)){$adb=(Get-Command adb.exe -ErrorAction Stop).Source}
$log='Microsoft-Windows-Kernel-PnP/Device Management'
$start=Get-Date
$timer=[System.Diagnostics.Stopwatch]::StartNew()
$rows=while($timer.Elapsed.TotalSeconds -lt $Seconds){
    $devices=& $adb -P $Port devices -l
    $phone=@($devices|Where-Object {$_ -like "*model:$Model *"})
    $path='-'
    $transport='-'
    $status='未识别'
    if($phone.Count -eq 1){
        if($phone[0] -match 'usb:(\S+)'){$path=$Matches[1]}
        if($phone[0] -match 'transport_id:(\d+)'){$transport=$Matches[1]}
        if($phone[0] -match '^\S+\s+device\s'){$status='在线'}
    }
    [pscustomobject]@{Time=(Get-Date).ToString('HH:mm:ss.fff');State=$status;Usb=$path;Transport=$transport}
    Start-Sleep -Milliseconds 950
}
$end=Get-Date
$events=try{
    @(Get-WinEvent -FilterHashtable @{LogName=$log;Id=1010;StartTime=$start;EndTime=$end} -ErrorAction Stop |
        Where-Object {$_.Message -match "USB\\VID_$Vendor&PID_"})
}catch{
    if($_.FullyQualifiedErrorId -notlike 'NoMatchingEventsFound*'){throw}
    @()
}
"观察区间 $($start.ToString('HH:mm:ss')) 至 $($end.ToString('HH:mm:ss'))，Windows 同厂商 USB 设备移除记录 $(@($events).Count) 条"
$rows|Group-Object State,Usb,Transport|Select-Object Count,Name|Format-Table -AutoSize
if($events){$events|ForEach-Object{$_.TimeCreated.ToString('HH:mm:ss.fff')}}
