param([switch]$Offline,[switch]$Lint)
$ErrorActionPreference='Stop'
$tools=Join-Path $env:LOCALAPPDATA 'ChangJiDev'
if(Test-Path "$tools\sdk\platforms\android-35\android.jar"){$env:ANDROID_HOME="$tools\sdk"}
if(Test-Path 'C:\Program Files\Java\jdk-21.0.10\bin\java.exe'){$env:JAVA_HOME='C:\Program Files\Java\jdk-21.0.10'}
$source=$PSScriptRoot
New-Item -ItemType Directory -Path $tools -Force | Out-Null
if($source -match '[^\x00-\x7F]'){
    $aliasPath=Join-Path $tools 'Studio'
    if(!(Test-Path -LiteralPath $aliasPath)){
        New-Item -ItemType Junction -Path $aliasPath -Target $source | Out-Null
    }
    if((Get-Item -LiteralPath $aliasPath).Target -ne $source){throw 'Studio 路径已被其他项目占用，请改用独立英文路径'}
    $source=$aliasPath
}
Push-Location -LiteralPath $source
try{
    $tasks=@(':app:assembleDebug',':app:testDebugUnitTest','--console=plain')
    if($Offline){$tasks+='--offline'}
    if($Lint){$tasks+=':app:lintDebug'}
    if(Test-Path "$env:USERPROFILE\.m2\repository\org\robolectric\nativeruntime-dist-compat\1.0.16\nativeruntime-dist-compat-1.0.16.jar"){$tasks+='-PlocalRobo'}
    if(Test-Path "$tools\gradle-8.11.1\bin\gradle.bat"){
        $env:GRADLE_USER_HOME="$tools\cache"
        & "$tools\gradle-8.11.1\bin\gradle.bat" @tasks
    }else{& .\gradlew.bat @tasks}
    if($LASTEXITCODE -ne 0){throw 'Gradle 构建或测试失败'}
}finally{Pop-Location}
