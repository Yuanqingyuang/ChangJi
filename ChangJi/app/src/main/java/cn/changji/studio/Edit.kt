@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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

import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.ui.PlayerView
import androidx.lifecycle.compose.LifecycleResumeEffect

@Composable fun Library(vm:Studio,album:()->Unit){
    val p=vm.project
    var query by remember{mutableStateOf("")}
    var batch by remember{mutableStateOf(false)}
    var ids by remember{mutableStateOf(setOf<String>())}
    val selecting=vm.target!=null||vm.replace!=null
    Column(Modifier.fillMaxSize().padding(horizontal=16.dp)){
        Field("搜索标题、分组或标签",query){query=it}
        if(selecting)BoxNote(p.shots.find{it.id==vm.target}?.let{"为「"+it.name+"」选片"}?:"选择替换片段")
        if(p.clips.isEmpty())Form{
            Heading("还没有素材")
            Hint("可以从系统相册导入视频，也可以直接拍一段。")
            Primary("从相册导入",click=album)
            Link("去拍摄"){vm.tab(Page.CAMERA)}
        }
        LazyColumn(Modifier.weight(1f)){
            items(p.clips.filter{(it.name+" "+it.tags+" "+it.group+" "+it.note).contains(query,true)},key={it.id}){c->
                Row(Modifier.fillMaxWidth().padding(vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically){
                    Row(Modifier.weight(1f).clickable{
                        if(!c.available)vm.say("原片访问已失效，请重新导入")
                        else if(batch)ids=if(c.id in ids)ids-c.id else ids+c.id else vm.play(c)
                    },horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically){
                        Thumb(c)
                        Column(Modifier.weight(1f)){
                            Text(c.name,maxLines=2,fontWeight=FontWeight.Bold)
                            Hint(listOf(c.group,c.tags).filter{it.isNotBlank()}.joinToString(" · ").ifBlank{"未整理"})
                            if(c.note.isNotEmpty())Text(c.note,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=13.sp)
                            Text(if(c.available)c.quality else "访问失效，请重新导入",color=Rust,fontSize=13.sp)
                        }
                    }
                    when{
                        batch->Checkbox(c.id in ids,{ids=if(it)ids+c.id else ids-c.id},enabled=c.available)
                        selecting&&c.available->Link("用这段"){vm.choose(Cut(c.id,0,c.duration))}
                        else->Tool(Icons.Default.Edit,"编辑"){vm.edit(c)}
                    }
                }
                HorizontalDivider(color=Peach)
            }
        }
        if(!selecting&&p.clips.isNotEmpty())RowLine{
            Link(if(batch)"取消" else "多选"){batch=!batch;ids=emptySet()}
            if(batch)Primary("加入成片 · "+ids.size,Modifier.weight(1f),ids.isNotEmpty()){
                runCatching{ids.fold(p){state,id->state.select(Cut(id,0,p.clip(id)!!.duration))}}
                    .onSuccess{vm.change(it);vm.tab(Page.PREVIEW)}.onFailure{vm.say("部分片段不可用或已锁定")}
            }else Primary("预览 · "+clock(p.duration()),Modifier.weight(1f),p.cuts.isNotEmpty()){vm.tab(Page.PREVIEW)}
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.ExperimentalApi::class)
@Composable fun Film(vm:Studio,c:Clip?=null){
    val ctx=LocalContext.current
    val p=vm.project
    val player=remember(c?.id,p.revision){
        runCatching<Player>{
            if(c!=null)ExoPlayer.Builder(ctx).build().apply{setMediaItem(MediaItem.fromUri(c.uri));seekTo(vm.seek)}
            else CompositionPlayer.Builder(ctx).build().apply{setComposition(composition(p,720))}
        }.getOrNull()
    }
    if(player==null){BoxNote("当前素材无法预览，请换片或检查授权");return}
    DisposableEffect(player){
        player.addListener(object:Player.Listener{
            override fun onPlayerError(error:PlaybackException){vm.say("播放失败，请检查素材格式和授权")}
        })
        player.prepare()
        onDispose{player.release()}
    }
    LifecycleResumeEffect(player){onPauseOrDispose{player.pause()}}
    key(player){
        AndroidView(factory={PlayerView(it).apply{this.player=player;controllerShowTimeoutMs=2500;showController()}},
            modifier=Modifier.fillMaxWidth().height(if(c==null)310.dp else 330.dp).clip(RoundedCornerShape(18.dp)))
    }
}

@Composable fun Range(c:Clip,current:Cut,update:(Cut)->Unit){
    Sheet{
        Text("取用区间 · "+clock(current.length),fontWeight=FontWeight.Bold)
        Text("入点 "+clock(current.start)+"    出点 "+clock(current.end))
        RangeSlider(value=current.start.toFloat()..current.end.toFloat(),onValueChange={
            val a=it.start.toLong();val b=it.endInclusive.toLong().coerceAtMost(c.duration)
            if(b-a>=minOf(c.duration,200L))update(current.copy(start=a,end=b))
        },valueRange=0f..c.duration.toFloat(),enabled=!current.lock)
        Hint("保留原片，可再次选用其他区间。")
        if(!current.lock&&c.duration>=1000){
            val ctx=LocalContext.current
            val scope=rememberCoroutineScope()
            var loading by remember(c.id){mutableStateOf(false)}
            var points by remember(c.id){mutableStateOf<List<Long>?>(null)}
            if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
            else if(points==null)Link("查找画面变化点 · 本机"){
                loading=true
                scope.launch{
                    try{points=suggestPoints(ctx,c)}
                    finally{loading=false}
                }
            }else{
                if(points.isNullOrEmpty())Hint("未找到明显变化，建议回看并保留完整动作。")
                else Hint("取样估计，可能是运镜或明暗变化。请核对说话和动作是否完整。")
                points.orEmpty().forEach{ms->
                    RowLine{
                        Text(clock(ms))
                        if(ms<=current.end-200)Link("设为入点"){update(current.copy(start=ms))}
                        if(ms>=current.start+200)Link("设为出点"){update(current.copy(end=ms))}
                    }
                }
            }
        }
    }
}
@Composable fun PlayerScreen(vm:Studio){
    val c=vm.project.clip(vm.active)?:return
    val chosen=vm.target?.let{vm.project.chosen(it)}?.takeIf{it.source==c.id}
    var cut by remember{mutableStateOf(Cut(c.id,chosen?.start?:0,chosen?.end?:c.duration))}
    Form{
        Film(vm,c)
        Heading(c.name)
        Hint(c.quality+" · "+if(c.audio)"原声" else "静音")
        if(c.note.isNotBlank())Text(c.note)
        Range(c,cut){cut=it}
        val outside=vm.proof?.let{it !in cut.start until cut.end}==true
        if(outside)BoxNote("参考画面已在区间外，请核对后手动采用。")
        Primary(if(outside)"确认手动选用" else "用这段"){if(outside)vm.proof=null;vm.choose(cut)}
        Link("暂时不用"){vm.back()}
    }
}
@Composable fun Editor(vm:Studio){
    val p=vm.project
    val c=p.clip(vm.active)?:return
    var x by remember{mutableStateOf(c)}
    var ask by remember{mutableStateOf(false)}
    Form{
        Thumb(c,Modifier.fillMaxWidth().height(160.dp))
        Field("标题",x.name){x=x.copy(name=it)}
        Field("标签",x.tags){x=x.copy(tags=it)}
        Field("分组",x.group){x=x.copy(group=it)}
        Field("描述",x.note,160){x=x.copy(note=it)}
        Field("成片文字贴纸",x.sticker,18){x=x.copy(sticker=it)}
        Primary("保存修改",enabled=x.name.isNotBlank()){
            vm.change(p.copy(clips=p.clips.map{if(it.id==x.id)x.copy(quality=it.quality) else it}));vm.back()
        }
        Link("删除这条"){ask=true}
    }
    if(ask)Ask("删除素材？","将同时从成片和清单移除。导入原件与已导出成片保留。","确认删除",{ask=false}){vm.delete(c)}
}

@Composable fun Preview(vm:Studio){
    val p=vm.project
    if(p.cuts.isEmpty()||p.invalid()){
        Form{Heading(if(p.cuts.isEmpty())"先选一段素材" else "部分素材已失效")
            Primary("打开素材库"){vm.tab(Page.LIBRARY)}
            p.cuts.filter{p.clip(it.source)?.available!=true}.forEach{c->
                Text(p.clip(c.source)?.name.orEmpty()+" · "+clock(c.length))
                if(c.lock)Link("解锁后调整"){vm.change(p.copy(cuts=p.cuts.map{if(it==c)c.copy(lock=false)else it}))}
                else RowLine{
                    Link("换片"){vm.replace=c.id;vm.page=Page.LIBRARY}
                    Link("移除失效片段"){vm.change(p.copy(cuts=p.cuts-c))}
                }
            }
        };return
    }
    val i=vm.selected.coerceIn(p.cuts.indices)
    val current=p.cuts[i]
    val c=p.clip(current.source)!!
    var trim by remember(current){mutableStateOf(current)}
    var title by remember(p.title){mutableStateOf(p.title)}
    SideEffect{vm.unsaved=title!=p.title||trim!=current}
    DisposableEffect(Unit){onDispose{vm.unsaved=false}}
    var audio by remember{mutableStateOf(false)}
    var verb by remember(current){mutableStateOf(false)}
    var audioOrder by remember{mutableStateOf(false)}
    var remove by remember{mutableStateOf(false)}
    fun move(j:Int){
        if(j !in p.cuts.indices||p.cuts[j].lock||current.lock)return vm.say("请检查边界或先解锁")
        val cuts=p.cuts.toMutableList();cuts.removeAt(i);cuts.add(j,current)
        vm.change(p.copy(cuts=cuts));vm.selected=j
    }
    Form{
        Film(vm)
        RowLine{Text("共 "+p.cuts.size+" 段 · "+clock(p.duration()));Link("声音与配乐"){audio=true}}
        LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            itemsIndexed(p.cuts,key={_,item->item.id}){j,item->
                Column(Modifier.width(86.dp).clip(RoundedCornerShape(12.dp)).clickable{vm.selected=j}
                    .background(if(i==j)Peach else Color.Transparent).padding(5.dp)){
                    Thumb(p.clip(item.source)!!,Modifier.size(76.dp,60.dp))
                    Text((if(item.lock)"锁 " else "")+clock(item.length),fontSize=13.sp)
                }
            }
            item{Tool(Icons.Default.Add,"添加片段"){vm.tab(Page.LIBRARY)}}
        }
        RowLine{
            Tool(Icons.AutoMirrored.Filled.KeyboardArrowLeft,"前移"){move(i-1)}
            Link("换片"){if(current.lock)vm.say("请先解锁")else{vm.replace=current.id;vm.page=Page.LIBRARY}}
            Link(if(current.lock)"解锁" else "锁定"){vm.change(p.copy(cuts=p.cuts.map{if(it==current)it.copy(lock=!it.lock)else it}))}
            Tool(Icons.Default.Delete,"移除"){if(current.lock)vm.say("请先解锁")else remove=true}
            Tool(Icons.AutoMirrored.Filled.KeyboardArrowRight,"后移"){move(i+1)}
        }
        if(p.performance&&p.cuts.size>1){
            Link(if(vm.busy)"取消请求" else "征求顺序建议"){
                if(vm.busy)vm.cancelNetwork() else audioOrder=true
            }
            if(vm.proposed.isNotEmpty())Sheet{
                Text("建议的片段顺序")
                vm.proposed.forEachIndexed{j,x->Hint((j+1).toString()+" · "+p.clip(x.source)?.name+"（原第 "+(p.cuts.indexOf(x)+1)+" 段）")}
                RowLine{Link("保持原序"){vm.proposed=emptyList()};Link("应用顺序"){vm.change(p.copy(cuts=vm.proposed));vm.selected=0}}
            }
        }
        Range(c,trim){trim=it}
        if(verb)CaptionDialog(vm,c,current){verb=false}
        Link("字幕 · "+cutCaptions(c,current).size+" 条"){verb=true}
        if(c.captions.any{it.start<current.start&&it.end>current.start||it.start<current.end&&it.end>current.end})
            Hint("裁剪位置经过字幕，请检查句子是否完整。")
        if(trim!=current){
            val outside=current.evidence?.let{it !in trim.start until trim.end}==true
            if(outside)BoxNote("裁剪会移除候选参考画面，请复核。")
            Primary("应用裁剪"){runCatching{p.select(if(outside)trim.copy(evidence=null)else trim,current.id)}
                .onSuccess{vm.change(it)}.onFailure{vm.say(it.message?:"无法裁剪")}}
        }
        Field("成片标题",title,22){title=it}
        if(title!=p.title)Primary("保存标题",enabled=title.isNotBlank()){vm.change(p.copy(title=title))}
        RowLine{Text("在画面显示标题");Switch(p.caption,{vm.change(p.copy(caption=it))})}
        if(vm.undo!=null)Link("撤销上一次剪辑"){vm.rollback()}
    }
    if(remove)Ask("从成片移除？","同时取消这段在清单中的关联，原片仍在素材库。","移除",{remove=false}){vm.change(p.copy(cuts=p.cuts-current))}
    if(audioOrder)Ask("请求顺序建议？","发送已选镜头名称、匿名编号、版本、时长要求和锁定状态，约 "+(runCatching{orderPayload(p).toByteArray().size}.getOrDefault(0))+" B。服务方 "+vm.provider+"，保留 "+vm.retention+"。不发送图片或音频。","允许本次",{audioOrder=false}){vm.request(order=true)}
    if(audio)AudioSettings(vm){audio=false}
}
@Composable fun AudioSettings(vm:Studio,close:()->Unit){
    val p=vm.project
    val ctx=LocalContext.current
    var music by remember{mutableStateOf(p.music)}
    var sound by remember{mutableStateOf(p.sound)}
    var orig by remember{mutableFloatStateOf(p.originalVolume)}
    var bg by remember{mutableFloatStateOf(p.musicVolume)}
    var duck by remember{mutableStateOf(p.ducking)}
    var processing by remember{mutableStateOf(false)}
    val audioScope=rememberCoroutineScope()
    val chooser=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)runCatching{ctx.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);music=uri.toString()}.onFailure{vm.say("无法保留音乐授权，请换一首")}
    }
    AlertDialog(onDismissRequest=close,title={Text("原声与配乐")},text={Column{
        RowLine{Text("保留原声");Switch(sound,{sound=it})}
        Slider(orig,{orig=it},enabled=sound)
        Link(if(music==null)"确认有使用权，选择本地音乐" else "更换已获授权的音乐"){chooser.launch(arrayOf("audio/*"))}
        if(music!=null){
            Text("配乐音量");Slider(bg,{bg=it})
            RowLine{Text("人声闪避 · 试验");Switch(duck,{duck=it})}
            Hint("在本机估算说话区间，可能把背景声当作人声。请试听确认。")
            Link("移除配乐"){music=null;duck=false}
        }
        if(processing)LinearProgressIndicator(Modifier.fillMaxWidth())
    }},confirmButton={Link(if(processing)"分析中" else "应用并试听"){
        if(!processing)audioScope.launch{
            processing=true
            try{
                val ranges=mutableMapOf<String,List<SpeechRange>>()
                if(duck&&music!=null&&sound)for(cut in p.cuts){
                    val clip=p.clip(cut.source)?:continue
                    if(!clip.audio)continue
                    val probe=SpeechProbe()
                    readSpeech(ctx,clip,cut.start,cut.end,probe::accept)
                    ranges[clip.id]=ranges[clip.id].orEmpty()+probe.ranges
                }
                val current=vm.project
                vm.change(current.copy(music=music,sound=sound,originalVolume=orig,musicVolume=bg,ducking=duck,
                    clips=current.clips.map{it.copy(speech=ranges[it.id].orEmpty().sortedBy{r->r.start})}))
                close()
            }catch(e:Exception){if(isActive)vm.say("音频读取失败，可以关闭闪避再试")}
            finally{processing=false}
        }
    }},dismissButton={Link("取消",close)})
}

@Composable fun ExportScreen(vm:Studio){
    val p=vm.project
    val ctx=LocalContext.current
    var width by remember{mutableIntStateOf(1080)}
    val problem=p.idea.goal.conflict(p.duration())
    Form{
        Heading(p.title)
        Sheet{
            Text("实际时长 "+clock(p.duration())+" · "+p.cuts.size+" 段")
            Hint("竖屏 9∶16   MP4   系统相册 / 场记")
            Hint(listOfNotNull(if(p.sound&&p.cuts.any{p.clip(it.source)?.audio==true})"原声" else null,if(p.music!=null)"配乐" else null).joinToString(" + ").ifEmpty{"静音"})
        }
        val output=vm.exported
        if(output!=null){
            BoxNote("已保存到系统相册")
            Primary("播放成片"){runCatching{ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(output,"video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))}.onFailure{vm.say("请在系统相册打开")}}
            Link("继续拍摄"){vm.tab(Page.CAMERA)}
        }else if(vm.exportState!=null){
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(vm.exportState.orEmpty());Hint("请保持页面开启，完成后可在相册中播放。")
            Link("取消导出"){vm.exportJob?.cancel()}
        }else{
            if(p.missing().isNotEmpty())BoxNote("未选镜头 · "+p.missing().joinToString("、"){it.name}+"。可以继续保存。")
            p.cuts.mapNotNull{p.clip(it.source)}.distinct().filter{it.quality!="抽查未见异常"}.forEach{Hint(it.name+" · "+it.quality)}
            if(problem!=null){
                BoxNote(problem+"，已保留全部选段。可返回调整或修改时长要求。")
                Link("接受实际时长，取消原时限"){vm.change(p.copy(idea=p.idea.copy(goal=Goal())))}
            }
            RowLine{Text("清晰度");Link(if(width==1080)"1080p 高清 ▾" else "720p 标清 ▾"){width=if(width==1080)720 else 1080}}
            vm.message?.let{BoxNote(it);Link("以 720p 重试"){width=720;vm.export(720)}}
            Primary("确认保存到相册",enabled=problem==null&&!p.invalid()){vm.export(width)}
            Link("回去调整"){vm.back()}
        }
    }
}
