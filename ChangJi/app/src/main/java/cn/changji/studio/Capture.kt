package cn.changji.studio

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.*

import android.Manifest.permission.*
import android.content.pm.PackageManager
import androidx.camera.core.CameraSelector
import androidx.camera.video.*
import androidx.camera.view.*
import androidx.camera.view.video.AudioConfig
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.io.File
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.geometry.Offset

@android.annotation.SuppressLint("MissingPermission")
@Composable fun CameraScreen(vm:Studio,album:()->Unit){
    val ctx=LocalContext.current
    val owner=LocalLifecycleOwner.current
    val p=vm.project
    val controller=remember{LifecycleCameraController(ctx).apply{
        setEnabledUseCases(CameraController.VIDEO_CAPTURE)
        videoCaptureQualitySelector=QualitySelector.fromOrderedList(listOf(Quality.FHD,Quality.HD,Quality.SD),FallbackStrategy.lowerQualityOrHigherThan(Quality.SD))
    }}
    fun allowed(perm:String)=ctx.checkSelfPermission(perm)==PackageManager.PERMISSION_GRANTED
    var camera by remember{mutableStateOf(allowed(CAMERA))}
    var mic by remember{mutableStateOf(allowed(RECORD_AUDIO))}
    var bound by remember{mutableStateOf(false)}
    var record by remember{mutableStateOf<Recording?>(null)}
    var duration by remember{mutableLongStateOf(0)}
    var grid by remember{mutableStateOf(false)}
    var torch by remember{mutableStateOf(false)}
    var filter by remember{mutableIntStateOf(0)}
    var sticker by remember{mutableStateOf("")}
    var tool by remember{mutableStateOf("")}
    var zoom by remember{mutableFloatStateOf(1f)}
    val access=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){camera=it;if(!it)vm.say("仍可从相册导入，或在系统设置开启相机")}
    val audio=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){mic=it;if(!it)vm.say("已切换为静音拍摄")}
    LifecycleResumeEffect(Unit){
        camera=allowed(CAMERA)
        if(!allowed(RECORD_AUDIO))mic=false
        onPauseOrDispose{record?.stop()}
    }
    DisposableEffect(camera,owner){
        var current=true
        if(camera){
            val future=controller.initializationFuture
            future.addListener({
                if(current)runCatching{future.get();controller.bindToLifecycle(owner);bound=true}
                    .onFailure{vm.say("相机暂不可用，可从相册导入")}
            },ctx.mainExecutor)
        }
        onDispose{current=false;record?.stop();controller.unbind();bound=false}
    }
    val t=p.shots.find{it.id==vm.target}?:p.next()
    val last=p.clip(vm.last)
    fun capture(){
        if(vm.recording){record?.stop();return}
        if(!camera){access.launch(CAMERA);return}
        if(!bound||vm.finalizing){vm.say("相机准备中");return}
        val file=File(vm.store.dir(p.id),uid()+".mp4")
        val shot=vm.target
        vm.persist()
        try{
            vm.recording=true;duration=0;vm.last=null
            record=controller.startRecording(FileOutputOptions.Builder(file).build(),
                AudioConfig.create(mic&&allowed(RECORD_AUDIO)),ctx.mainExecutor){e->
                duration=e.recordingStats.recordedDurationNanos/1000000
                if(e is VideoRecordEvent.Finalize){
                    record=null
                    vm.finish(file,shot,filter,sticker,e.hasError())
                }
            }
        }catch(e:Exception){vm.recording=false;vm.say("录制失败，请检查相机权限或换用静音")}
    }
    CompositionLocalProvider(LocalContentColor provides Color.White){
        Box(Modifier.fillMaxSize()){
            if(camera)AndroidView(factory={PreviewView(it).apply{
                implementationMode=PreviewView.ImplementationMode.COMPATIBLE
                this.controller=controller
            }},modifier=Modifier.fillMaxSize(),update={view->
                val matrix=android.graphics.ColorMatrix()
                if(filter==1)matrix.setScale(1.1f,1f,.84f,1f)
                if(filter==2)matrix.setSaturation(0f)
                view.setRenderEffect(if(filter==0)null else android.graphics.RenderEffect.createColorFilterEffect(android.graphics.ColorMatrixColorFilter(matrix)))
            })
            if(grid)Canvas(Modifier.fillMaxSize()){
                for(i in 1..2){
                    val x=size.width*i/3;val y=size.height*i/3
                    drawLine(Color.White.copy(.5f),Offset(x,0f),Offset(x,size.height))
                    drawLine(Color.White.copy(.5f),Offset(0f,y),Offset(size.width,y))
                }
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(.6f),.25f to Color.Transparent,.5f to Color.Transparent,1f to Color(0xff141210))))
            if(!camera)Column(Modifier.align(Alignment.Center).offset(y=(-55).dp).padding(28.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)){
                Icon(Icons.Default.Videocam,null,Modifier.size(54.dp),tint=Orange)
                Text("拍摄需要相机权限",fontSize=21.sp)
                Text("收音可单独开启，也可以直接从相册选片。",fontSize=14.sp)
                Primary("允许使用相机"){access.launch(CAMERA)}
                TextButton(album){Text("从相册导入",color=Orange)}
            }
            Column(Modifier.fillMaxSize().padding(16.dp),horizontalAlignment=Alignment.CenterHorizontally){
                if(vm.recording)Text("●  "+clock(duration),Modifier.background(Color.Black.copy(.65f),CircleShape).padding(12.dp),color=Orange)
                else RowLine{
                    if(vm.target!=null)Tool(Icons.Default.Close,"返回镜头清单"){vm.tab(Page.LIST)}
                    Tool(if(torch)Icons.Default.FlashOn else Icons.Default.FlashOff,"补光"){
                        if(controller.cameraInfo?.hasFlashUnit()==true){torch=!torch;controller.enableTorch(torch)}else vm.say("当前镜头不支持补光")
                    }
                    TextButton({tool="模式"},colors=ButtonDefaults.textButtonColors(contentColor=Color.White,containerColor=Color.Black.copy(.5f))){Text(if(p.performance)"性能 ▾" else "快速 ▾")}
                    Tool(Icons.Default.GridOn,"网格"){grid=!grid}
                    Tool(if(mic)Icons.Default.Mic else Icons.Default.MicOff,"收音"){
                        if(allowed(RECORD_AUDIO))mic=!mic else audio.launch(RECORD_AUDIO)
                    }
                }
                if(sticker.isNotBlank())Text(sticker,Modifier.background(Color.Black.copy(.5f)).padding(6.dp))
                Box(Modifier.weight(1f).fillMaxWidth()){
                    if(!vm.recording&&camera)Column(Modifier.align(Alignment.TopEnd).padding(top=12.dp)){
                        listOf("滤镜" to Icons.Default.FilterVintage,"贴纸" to Icons.Default.EmojiEmotions).forEach{(title,image)->
                            Column(Modifier.padding(vertical=5.dp).background(Color.Black.copy(.38f),RoundedCornerShape(15.dp)).clickable{tool=title}.padding(9.dp),horizontalAlignment=Alignment.CenterHorizontally){
                                Icon(image,title);Text(title,fontSize=13.sp)
                            }
                        }
                    }
                }
                if(!vm.recording){
                    if(camera)Row(Modifier.background(Color.Black.copy(.5f),CircleShape)){
                        listOf(.5f,1f,2f).forEach{n->TextButton({
                            controller.zoomState.value?.let{
                                zoom=n.coerceIn(it.minZoomRatio,it.maxZoomRatio);controller.setZoomRatio(zoom)
                                if(zoom!=n)vm.say("已到镜头变焦范围边界")
                            }
                        }){Text(n.toString().removeSuffix(".0")+"×",color=if(zoom==n)Orange else Color.White)}}
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xcc28231f)).border(1.dp,Color.White.copy(.2f),RoundedCornerShape(18.dp))
                        .clickable{if(last!=null){vm.target=t?.id;vm.play(last,Page.CAMERA)}else vm.tab(Page.LIST)}.padding(14.dp),
                        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        Icon(if(last!=null)Icons.Default.PlayCircle else Icons.Default.Movie,null,tint=Orange)
                        Column(Modifier.weight(1f)){
                            Text(if(last!=null)"已存入素材库 · "+clock(last.duration) else t?.name?:"想拍什么？",fontWeight=FontWeight.Bold)
                            Text(if(last!=null)"点此回看选用，或继续拍摄" else t?.cue?:"写一句想法，获取镜头建议",fontSize=14.sp,maxLines=2)
                        }
                        Icon(Icons.Default.ChevronRight,null)
                    }
                }
                Spacer(Modifier.height(15.dp))
                RowLine{
                    Box(Modifier.width(70.dp),contentAlignment=Alignment.Center){if(!vm.recording)Column(Modifier.clickable(onClick=album),horizontalAlignment=Alignment.CenterHorizontally){
                        Icon(Icons.Default.PhotoLibrary,null,Modifier.size(30.dp));Text("相册",fontSize=14.sp)
                    }}
                    Box(Modifier.size(78.dp).border(3.dp,Color.White,CircleShape).clip(CircleShape)
                        .semantics{contentDescription=if(vm.recording)"停止录制" else "开始录制"}
                        .clickable(enabled=!vm.finalizing,role=Role.Button){capture()},contentAlignment=Alignment.Center){
                        if(vm.finalizing)CircularProgressIndicator(color=Orange)
                        else Box(Modifier.size(if(vm.recording)32.dp else 62.dp).background(Orange,if(vm.recording)RoundedCornerShape(7.dp)else CircleShape))
                    }
                    Column(Modifier.width(70.dp).clickable(enabled=!vm.recording&&bound){
                        val new=if(controller.cameraSelector==CameraSelector.DEFAULT_BACK_CAMERA)CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                        runCatching{require(controller.hasCamera(new));controller.cameraSelector=new;torch=false;zoom=1f}.onFailure{vm.say("无法切换到另一镜头")}
                    },horizontalAlignment=Alignment.CenterHorizontally){
                        if(!vm.recording){Icon(Icons.Default.Cameraswitch,null,Modifier.size(30.dp));Text("翻转",fontSize=14.sp)}
                    }
                }
            }
        }
    }
    if(tool.isNotEmpty()){
        val list=when(tool){"模式"->listOf("快速 · 手动选片","性能 · 可申请画面分析");"滤镜"->listOf("原片","暖阳","黑白");else->listOf("无","今日现场","好久不见","毕业快乐")}
        AlertDialog(onDismissRequest={tool=""},title={Text(tool)},text={Column{list.forEachIndexed{i,name->Link(name){
            when(tool){"模式"->{vm.cancelNetwork();vm.change(p.copy(performance=i==1),false)};"滤镜"->filter=i;else->sticker=if(i==0)"" else name}
            tool=""
        }}}},confirmButton={Link("关闭"){tool=""}})
    }
}
