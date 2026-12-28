$ErrorActionPreference='Stop'
$src=$PSScriptRoot
# Pilot is installed on staff phones, so it needs a private key. Create it once, outside this folder:
#   keytool -genkeypair -keystore <path> -alias <alias> -keyalg RSA -keysize 4096 -validity 9125
foreach($name in 'EUP_KEYSTORE','EUP_KEY_ALIAS','EUP_KEYSTORE_PASSWORD'){
    if(![Environment]::GetEnvironmentVariable($name)){throw "Set $name before building Pilot"}
}
if(!(Test-Path $env:EUP_KEYSTORE)){throw "Release keystore not found: $env:EUP_KEYSTORE"}
$sdk=Join-Path $env:USERPROFILE 'AppData\Local\Android\Sdk'
$bt=Join-Path $sdk 'build-tools\35.0.0'
$jar=Join-Path $sdk 'platforms\android-35\android.jar'
$jdk=(Get-ChildItem "$env:ProgramFiles\Microsoft\jdk-21*" -Directory | Select-Object -First 1).FullName
$env:JAVA_HOME=$jdk
$env:Path="$jdk\bin;$env:Path"
$build=Join-Path ([IO.Path]::GetTempPath()) ("eup-android-"+[guid]::NewGuid())
New-Item -ItemType Directory "$build/classes","$build/gen","$build/dex" | Out-Null
function Run($exe,$arguments){ & $exe @arguments; if($LASTEXITCODE){throw "$exe failed ($LASTEXITCODE)"} }
[xml]$svg=Get-Content "$src/logo.svg" -Raw
$paths=foreach($p in $svg.SelectNodes("//*[local-name()='g']/*[local-name()='path']")){
    $fill=if($p.fill -eq 'black'){'#000000'}else{$p.fill}
    '<path android:fillColor="'+$fill+'" android:pathData="'+$p.d+'"/>'
}
$vector='<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="97dp" android:height="64dp" android:viewportWidth="97" android:viewportHeight="64">'+($paths -join '')+'</vector>'
[IO.File]::WriteAllText("$src/res/drawable/logo.xml",$vector)
Run "$bt/aapt2.exe" @('compile','--dir',"$src/res",'-o',"$build/res.zip")
Run "$bt/aapt2.exe" @('link','-o',"$build/app.apk",'--manifest',"$src/AndroidManifest.xml",'-I',$jar,'--java',"$build/gen","$build/res.zip")
$sources=@(Get-ChildItem "$src/src","$build/gen" -Recurse -Filter *.java | ForEach-Object FullName)
Run "$jdk/bin/javac.exe" (@('-encoding','UTF-8','--release','8','-classpath',$jar,'-d',"$build/classes")+$sources)
Run "$jdk/bin/jar.exe" @('cf',"$build/classes.jar",'-C',"$build/classes",'.')
Run "$bt/d8.bat" @('--min-api','26','--lib',$jar,'--output',"$build/dex","$build/classes.jar")
Run "$jdk/bin/jar.exe" @('uf',"$build/app.apk",'-C',"$build/dex",'classes.dex')
Run "$bt/zipalign.exe" @('-f','4',"$build/app.apk","$build/aligned.apk")
$out=Join-Path (Split-Path $src) 'EuP-Pilot-1.16.0.apk'
Run "$bt/apksigner.bat" @('sign','--ks',$env:EUP_KEYSTORE,'--ks-key-alias',$env:EUP_KEY_ALIAS,'--ks-pass','env:EUP_KEYSTORE_PASSWORD','--out',$out,"$build/aligned.apk")
Run "$bt/apksigner.bat" @('verify',$out)
Write-Output $out
