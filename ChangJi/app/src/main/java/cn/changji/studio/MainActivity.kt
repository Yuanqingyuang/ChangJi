package cn.changji.studio
import androidx.core.net.toUri
import androidx.core.content.edit

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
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

import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.activity.result.PickVisualMediaRequest
import android.os.Bundle
import androidx.core.view.WindowCompat

val Orange=Color(0xFFF79B55)
val Rust=Color(0xFF914315)
val Ink=Color(0xFF211A14)
val Paper=Color(0xFFFBF9F6)
val Peach=Color(0xFFF8E8D9)
val Muted=Color(0xFF706357)

class MainActivity:ComponentActivity(){
    val studio by viewModels<Studio>()
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent{
            val darkCamera=studio.agreed&&studio.page==Page.CAMERA
            SideEffect{
                WindowCompat.getInsetsController(window,window.decorView).apply{
                    isAppearanceLightStatusBars=!darkCamera
                    isAppearanceLightNavigationBars=!darkCamera
                }
            }
            val surface=if(studio.warm)Color(0xFFF4E9DA)else Paper
            MaterialTheme(colorScheme=lightColorScheme(primary=Rust,onPrimary=Color.White,background=surface,
                surface=surface,onSurface=Ink,onBackground=Ink,secondaryContainer=Peach,onSecondaryContainer=Rust)){
                StudioRoot(studio)
            }
        }
    }
}

@Composable fun Heading(t:String)=Text(t,fontSize=24.sp,fontFamily=FontFamily.Serif,fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis)
@Composable fun Hint(t:String)=Text(t,color=Muted,fontSize=14.sp,lineHeight=21.sp)
@Composable fun BoxNote(t:String,action:(()->Unit)?=null){
    Text(t,Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Peach)
        .then(if(action==null)Modifier else Modifier.clickable(onClick=action)).padding(15.dp),color=Rust,lineHeight=23.sp)
}
@Composable fun Primary(title:String,modifier:Modifier=Modifier,enabled:Boolean=true,click:()->Unit){
    Button(click,modifier.fillMaxWidth().heightIn(min=50.dp),enabled,shape=RoundedCornerShape(16.dp),colors=ButtonDefaults.buttonColors(containerColor=Orange,contentColor=Ink)){
        Text(title,fontWeight=FontWeight.Bold,fontSize=16.sp)
    }
}
@Composable fun Link(t:String,action:()->Unit){TextButton(onClick=action){Text(t,fontWeight=FontWeight.SemiBold)}}
@Composable fun Tool(i:ImageVector,l:String,action:()->Unit){IconButton(action){Icon(i,l)}}
@Composable fun RowLine(content:@Composable RowScope.()->Unit){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween,content=content)
}
@Composable fun Sheet(content:@Composable ColumnScope.()->Unit){
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(19.dp)).background(Color.White).padding(15.dp),verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
}
@Composable fun Form(content:@Composable ColumnScope.()->Unit){
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),verticalArrangement=Arrangement.spacedBy(14.dp),content=content)
}
@Composable fun Field(title:String,value:String,limit:Int=40,change:(String)->Unit){
    OutlinedTextField(value,{change(it.take(limit))},label={Text(title)},modifier=Modifier.fillMaxWidth(),
        singleLine=limit<=60,shape=RoundedCornerShape(14.dp))
}
@Composable fun Ask(title:String,desc:String,label:String,close:()->Unit,yes:()->Unit){
    AlertDialog(onDismissRequest=close,title={Text(title)},text={Text(desc)},confirmButton={Link(label){close();yes()}},dismissButton={Link("取消",close)})
}
@Composable fun Thumb(c:Clip,modifier:Modifier=Modifier){
    val ctx=LocalContext.current
    val bitmap by produceState<android.graphics.Bitmap?>(null,c.uri){value=withContext(Dispatchers.IO){frame(ctx,c)}}
    Box(modifier.size(72.dp,84.dp).clip(RoundedCornerShape(12.dp)).background(Ink),contentAlignment=Alignment.Center){
        bitmap?.let{Image(it.asImageBitmap(),c.name,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)}?:Icon(Icons.Default.Movie,null,tint=Orange)
        Text(clock(c.duration).substringBefore('.'),Modifier.align(Alignment.BottomEnd).background(Color.Black.copy(.68f)).padding(3.dp),color=Color.White,fontSize=11.sp)
    }
}
@Composable fun StudioRoot(vm:Studio){
    val p=vm.project
    val snack=remember{SnackbarHostState()}
    val scope=rememberCoroutineScope()
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()){vm.import(it)}
    val album:()->Unit={if(!vm.importing)picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))}
    LaunchedEffect(Unit){for(m in vm.notices){snack.currentSnackbarData?.dismiss();scope.launch{snack.showSnackbar(m)}}}
    if(!vm.ready){Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){CircularProgressIndicator()};return}
    if(!vm.agreed){
        Surface(Modifier.fillMaxSize()){Form{
            Spacer(Modifier.height(55.dp));Icon(Icons.Default.Movie,null,Modifier.size(58.dp),tint=Rust)
            Heading("欢迎使用场记")
            BoxNote("不需要账号。拍摄的原片和草稿留在本机，导出后的视频保存在系统相册。")
            Text("拍摄时申请相机权限。收音或本机听写需要麦克风权限，拒绝后仍可选片或静音拍摄。")
            Text("默认离线使用。分析服务需另行设置和授权，发送静帧或转写音频前会逐次确认，不上传原始视频。")
            Primary("同意并继续"){vm.agreed=true;vm.store.prefs.edit{putBoolean("agreed",true)}}
            val activity=LocalActivity.current
            Link("暂不使用"){activity?.finish()}
        }}
        return
    }
    val camera=vm.page==Page.CAMERA
    val tabs=listOf(Triple(Page.LIBRARY,"素材库",Icons.Default.PhotoLibrary),Triple(Page.LIST,"场记",Icons.Default.Movie),
        Triple(Page.CAMERA,"拍摄",Icons.Default.Videocam),Triple(Page.PROFILE,"我的",Icons.Default.Person))
    val main=tabs.any{it.first==vm.page}&&vm.target==null&&vm.replace==null
    val dark=Color(0xFF141210)
    BackHandler(!camera||vm.recording||vm.target!=null){
        if(camera&&vm.target!=null&&!vm.recording)vm.tab(Page.LIST) else vm.back()
    }
    Box(Modifier.fillMaxSize().background(if(camera)dark else MaterialTheme.colorScheme.background).windowInsetsPadding(WindowInsets.safeDrawing).imePadding()){
        Column(Modifier.fillMaxSize()){
            if(!camera)Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically){
                if(!main)Tool(Icons.AutoMirrored.Filled.ArrowBack,"返回"){vm.back()}
                Box(Modifier.weight(1f).padding(start=7.dp)){Heading(when(vm.page){
                    Page.LIST->"场记";Page.LIBRARY->if(main)"素材库" else "选片";Page.PROFILE->"我的"
                    Page.NOTES->"拍摄计划";Page.PREVIEW->"预览成片";Page.PLAYER->"回看片段"
                    Page.EDIT->"编辑片段";Page.REVIEW->"分析确认";Page.PROJECTS->"本机草稿"
                    Page.EXPORT->"导出确认";Page.SETTINGS->"分析授权";else->"场记"
                })}
                when(vm.page){
                    Page.LIBRARY->Link(if(vm.importing)"导入中" else "＋ 导入",album)
                    Page.LIST->Link("改计划"){vm.page=Page.NOTES}
                    Page.PREVIEW->if(p.cuts.isNotEmpty())Link("导出"){if(vm.unsaved)vm.say("请先应用裁剪或保存标题")else{vm.message=null;vm.exported=null;vm.page=Page.EXPORT}}
                    Page.PLAYER->Link("编辑"){p.clip(vm.active)?.let{vm.edit(it)}}
                    else->Unit
                }
            }
            Box(Modifier.weight(1f)){
                key(vm.page,p.id){
                    when(vm.page){
                        Page.CAMERA->CameraScreen(vm,album)
                        Page.LIBRARY->Library(vm,album)
                        Page.NOTES->Notes(vm)
                        Page.LIST->Checklist(vm)
                        Page.PLAYER->PlayerScreen(vm)
                        Page.EDIT->Editor(vm)
                        Page.PREVIEW->Preview(vm)
                        Page.EXPORT->ExportScreen(vm)
                        Page.PROFILE->Profile(vm)
                        Page.REVIEW->Review(vm)
                        Page.PROJECTS->Projects(vm)
                        Page.SETTINGS->Settings(vm)
                    }
                }
            }
            // Keep the shutter at the same height when the controls disappear.
            if(main)Row(Modifier.fillMaxWidth().padding(vertical=5.dp).then(
                if(vm.recording)Modifier.alpha(0f).clearAndSetSemantics{} else Modifier
            )){
                tabs.forEach{(page,name,image)->
                    val color=if(page==vm.page){if(camera)Orange else Rust}else if(camera)Color.LightGray else Muted
                    Column(Modifier.weight(1f).clickable(enabled=!vm.recording){vm.tab(page)}.padding(vertical=7.dp),horizontalAlignment=Alignment.CenterHorizontally){
                        Icon(image,null,tint=color);Text(name,color=color,fontSize=13.sp)
                    }
                }
            }
        }
        SnackbarHost(snack,Modifier.align(Alignment.TopCenter))
        if(!vm.importing)vm.needsCopy?.let{uri->Ask("保留一份本机副本？","这段素材无法长期读取。复制到场记后可继续剪辑，不修改相册原件。","复制",{vm.pendingCopies=vm.pendingCopies-uri}){vm.import(listOf(uri),true)}}
    }
}
