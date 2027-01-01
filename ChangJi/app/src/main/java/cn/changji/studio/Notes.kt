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

import android.speech.*
import android.os.Bundle
import android.Manifest
import android.content.pm.PackageManager

@Composable fun Dictation(vm:Studio,done:(String)->Unit){
    val ctx=LocalContext.current
    var service by remember{mutableStateOf<SpeechRecognizer?>(null)}
    var listening by remember{mutableStateOf(false)}
    fun stop(){service?.destroy();service=null;listening=false}
    DisposableEffect(Unit){onDispose{stop()}}
    fun start(){
        if(!SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx))return vm.say("设备没有本机听写服务，请使用键盘")
        val input=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE,"zh-CN")
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true)
        runCatching{
            val rec=SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
            service=rec;listening=true
            rec.setRecognitionListener(object:RecognitionListener{
                override fun onReadyForSpeech(params:Bundle?){}
                override fun onBeginningOfSpeech(){}
                override fun onRmsChanged(rmsdB:Float){}
                override fun onBufferReceived(buffer:ByteArray?){}
                override fun onEndOfSpeech(){}
                override fun onError(error:Int){if(service===rec){stop();vm.say("本机听写不可用，已保留原文")}}
                override fun onResults(results:Bundle?){
                    if(service!==rec)return
                    results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(done)
                    stop()
                }
                override fun onPartialResults(partialResults:Bundle?){}
                override fun onEvent(eventType:Int,params:Bundle?){}
            })
            rec.checkRecognitionSupport(input,ctx.mainExecutor,object:RecognitionSupportCallback{
                override fun onSupportResult(support:RecognitionSupport){
                    if(service!==rec)return
                    if(support.installedOnDeviceLanguages.any{it.equals("zh-CN",true)||it.equals("zh-Hans-CN",true)})rec.startListening(input)
                    else{stop();vm.say("未安装本机普通话语言包，请使用键盘")}
                }
                override fun onError(error:Int){if(service===rec){stop();vm.say("无法确认本机听写支持，请使用键盘")}}
            })
        }.onFailure{stop();vm.say("听写未启动，请使用键盘")}
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){if(it)start()else vm.say("可以继续手动输入")}
    Link(if(listening)"结束听写" else "本机语音输入"){
        if(listening)service?.stopListening()
        else if(ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)start()
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }
}
@Composable fun Notes(vm:Studio){
    val p=vm.project
    var idea by remember{mutableStateOf(vm.pending?:p.idea)}
    var changed by remember{mutableStateOf(setOf<Int>())}
    var seconds by remember{mutableStateOf(if(idea.goal.ms==0L)"" else (idea.goal.ms/1000).toString())}
    LaunchedEffect(idea){vm.pending=idea}
    fun parse(input:String){
        val a=Planner.parse(input)
        idea=a.copy(topic=if(0 in changed)idea.topic else a.topic,focus=if(1 in changed)idea.focus else a.focus,goal=if(2 in changed)idea.goal else a.goal)
        if(2 !in changed)seconds=if(a.goal.ms==0L)"" else (a.goal.ms/1000).toString()
        vm.pending=idea
    }
    Form{
        Heading("你想拍什么？")
        Hint("比如，我在拍摄影社招新。剪半分钟。想突出作品。")
        Field("一句或几句话",idea.raw,300){parse(it)}
        RowLine{
            Dictation(vm){parse((idea.raw+it).take(300))}
            Link("先去拍"){vm.pending=idea;vm.tab(Page.CAMERA)}
        }
        Sheet{
            Field("场合",idea.topic){changed+=0;idea=idea.copy(topic=it)}
            Field("重点",idea.focus){changed+=1;idea=idea.copy(focus=it)}
            Field("成片秒数 · 留空按内容推荐",seconds,5){
                changed+=2;seconds=it.filter(Char::isDigit)
                val ms=(seconds.toLongOrNull()?:0)*1000
                idea=idea.copy(goal=if(ms==0L)Goal() else Goal(if(idea.goal.type==Limit.AUTO)Limit.APPROX else idea.goal.type,ms))
            }
            if(idea.goal.ms>0)RowLine{
                listOf(Limit.APPROX to "大约",Limit.MAX to "以内",Limit.EXACT to "正好").forEach{(type,label)->
                    FilterChip(idea.goal.type==type,{changed+=2;idea=idea.copy(goal=idea.goal.copy(type=type))},{Text(label)})
                }
            }
        }
        BoxNote("第一镜 · "+Planner.suggest(idea).first().cue)
        if(p.shots.isNotEmpty())Hint("更新会保留手改、锁定、已选片和已跳过的镜头。")
        Primary(if(p.shots.isEmpty())"生成清单" else "更新清单"){
            vm.plan(idea)
            if(vm.hasGrant())vm.request()
        }
    }
}
@Composable fun Checklist(vm:Studio){
    val p=vm.project
    val n=p.next()
    var editing by remember{mutableStateOf<Shot?>(null)}
    var batch by remember(vm.matches,p.excluded,p.shots,p.cuts){mutableStateOf(listOf<Match>())}
    var confirm by remember(batch){mutableStateOf(false)}
    if(confirm){
        val selected=batch.mapNotNull{p.clip(it.clip)}.distinctBy{it.id}
        val risks=selected.filter{it.quality!="抽查未见异常"}
        val description="将整段采用 "+selected.size+" 条素材，关联 "+batch.size+" 个镜头。同源重叠只计算一次。"+
            risks.joinToString(""){"\n"+it.name+" · "+it.quality}
        Ask("确认采用候选？",description,if(risks.isEmpty())"确认采用" else "了解风险，仍采用",{confirm=false}){
            runCatching{p.acceptMatches(batch)}.onSuccess{vm.change(it);batch=emptyList()}
                .onFailure{vm.say(it.message?:"候选已变化，请重新核对")}
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal=16.dp)){
        RowLine{Box(Modifier.weight(1f)){Heading(p.idea.topic)};Text("已选 "+p.done()+" / "+p.shots.size,color=Rust)}
        Hint(p.idea.focus+" · "+p.idea.goal.label())
        LinearProgressIndicator(progress={p.done().toFloat()/p.shots.size.coerceAtLeast(1)},modifier=Modifier.fillMaxWidth().padding(vertical=12.dp))
        val pending=p.clips.count{it.quality=="待检查"}
        BoxNote(when{
            p.away->"已撤场，可从现有素材选片。"
            pending>0->"还有 $pending 段待检查，可以继续录制。"
            vm.busy->"正在获取建议，仍可拍摄和选片。"
            vm.matches.isNotEmpty()->"有候选画面待确认，请回看原片。"
            n!=null->(if(n.missing)"建议补拍 · " else "下一镜 · ")+n.name+"　"+n.cue
            else->"可以预览已选片段，也可以继续添加镜头。"
        })
        LazyColumn(Modifier.weight(1f)){
            if(vm.suggestions.isNotEmpty())item{
                Sheet{
                    Text("云端建议 · 应用前核对")
                    vm.suggestions.forEach{Text(it.name+" · "+it.cue)}
                    Hint("保留手改、锁定、已选片和已跳过的镜头，替换其他建议。")
                    RowLine{Link("忽略"){vm.suggestions=emptyList()};Link("应用建议"){vm.plan(p.idea,vm.suggestions);vm.suggestions=emptyList()}}
                }
            }
            itemsIndexed(p.shots,key={_,s->s.id}){i,s->
                val used=p.chosen(s.id)
                val c=p.clip(used?.source)
                Row(Modifier.fillMaxWidth().padding(vertical=13.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    if(c!=null)Icon(Icons.Default.CheckCircle,"已选",tint=Color(0xff55734d))else Text((i+1).toString(),color=Rust)
                    Column(Modifier.weight(1f).clickable{editing=s}){
                        Text(s.name+(if(s.lock)" · 锁定" else ""),fontWeight=FontWeight.Bold)
                        Hint(when{c!=null->c.name+" · "+clock(used!!.length);s.skip->"已跳过";else->s.scale+" · "+s.reason})
                    }
                    if(c!=null)Box(Modifier.clickable{vm.target=s.id;vm.play(c,Page.LIST,used!!.start)}){Thumb(c,Modifier.size(48.dp))}
                    else if(!p.away&&!s.skip)Link(if(s.repeatable)"去拍" else "记录"){vm.last=null;vm.target=s.id;vm.page=Page.CAMERA}
                    if(s.skip)Link("恢复"){vm.change(p.changeShot(s.copy(skip=false)))}
                    else Link(if(c==null)"选片" else "换片"){vm.target=s.id;vm.page=Page.LIBRARY}
                }
                vm.matches.filter{it.shot==s.id&&c==null&&it.clip !in p.excluded}.forEach{match->
                    val clip=p.clip(match.clip)
                    if(clip!=null)Sheet{
                        Text(clip.name+" · "+clock(match.ms));Hint(match.reason)
                        RowLine{
                            Text(clip.quality,Modifier.weight(1f))
                            Link(if(match in batch)"取消勾选" else "勾选整段"){
                                batch=if(match in batch)batch-match else batch.filterNot{it.shot==s.id}+match
                            }
                        }
                        RowLine{
                            Link("回看确认"){vm.target=s.id;vm.proof=match.ms;vm.play(clip,Page.LIST,match.ms)}
                            Link("不推荐这段"){vm.change(p.copy(excluded=p.excluded+clip.id))}
                        }
                    }
                }
                HorizontalDivider(color=Peach)
            }
            item{
                RowLine{
                    Link("＋ 镜头"){editing=Shot("","")}
                    Link(if(p.performance)"性能模式" else "快速模式"){vm.cancelNetwork();vm.change(p.copy(performance=!p.performance),false)}
                    if(vm.undo!=null)Link("撤销"){vm.rollback()}
                }
                RowLine{
                    Link("文字规划"){vm.request()}
                    if(p.performance)Link("分析选片"){vm.page=Page.REVIEW}
                    if(vm.busy)Link("取消请求"){vm.cancelNetwork()}
                }
                Hint("点镜头名称可修改、调序、跳过或删除。")
            }
        }
        if(batch.isNotEmpty())RowLine{
            Link("取消勾选全部"){batch=emptyList()}
            Link("核对 "+batch.size+" 个候选"){confirm=true}
        }else Hint("已选 "+clock(p.duration())+" · 未拍完也可以预览")
        RowLine{
            Link(if(p.away)"回到现场" else "已撤场"){vm.change(p.copy(away=!p.away))}
            Primary(if(p.cuts.isEmpty())"去选片" else "预览成片",Modifier.weight(1f)){
                vm.tab(if(p.cuts.isEmpty())Page.LIBRARY else Page.PREVIEW)
            }
        }
    }
    editing?.let{original->
        var s by remember{mutableStateOf(original)}
        val index=p.shots.indexOf(original)
        fun move(j:Int){
            if(j !in p.shots.indices||s.lock||p.shots[j].lock)return vm.say("已到边界或镜头已锁定")
            val a=p.shots.toMutableList();a.removeAt(index);a.add(j,s);vm.change(p.copy(shots=a.map{it.copy(manual=true)}));editing=null
        }
        AlertDialog(onDismissRequest={editing=null},title={Text("镜头详情")},text={Column(Modifier.verticalScroll(rememberScrollState())){
            Field("镜头名称",s.name){s=s.copy(name=it)}
            Field("景别",s.scale){s=s.copy(scale=it)}
            Field("理由",s.reason){s=s.copy(reason=it)}
            Field("拍到什么时候停",s.cue,100){s=s.copy(cue=it)}
            RowLine{Text("锁定计划项");Switch(s.lock,{s=s.copy(lock=it)})}
            if(index>=0&&!s.lock){
                RowLine{Link("上移"){move(index-1)};Link("下移"){move(index+1)};Link("删除"){vm.change(p.withoutShot(s.id));editing=null}}
                RowLine{
                    Link("拆出细节"){vm.change(p.splitShot(s));editing=null}
                    if(index<p.shots.lastIndex&&!p.shots[index+1].lock)
                        Link("合并下一项"){vm.change(p.mergeShot(s));editing=null}
                }
                if(p.chosen(s.id)==null){
                    RowLine{
                        Link("跳过"){vm.change(p.changeShot(s.copy(skip=true)));editing=null}
                        Link("确认缺失"){vm.change(p.changeShot(s.copy(missing=true)));editing=null}
                    }
                    if(!p.away&&!s.skip){
                        Hint("错过现场或有人不愿出镜？替代镜头会单独记录，原镜头仍标为跳过。")
                        Link("改拍「"+Planner.alternative(s).name+"」"){vm.change(p.withAlternative(s));editing=null}
                    }
                }else Link("取消选用"){
                    val selected=p.chosen(s.id)!!
                    if(selected.lock)vm.say("请先在预览解锁")else{
                        vm.change(p.copy(cuts=p.cuts.mapNotNull{if(it!=selected)it else if(it.tasks.size==1)null else it.copy(tasks=it.tasks-s.id)}));editing=null
                    }
                }
            }
        }},confirmButton={Link("保存"){if(s.name.isNotBlank()){vm.change(if(index<0)p.copy(shots=p.shots+s.copy(manual=true)) else p.changeShot(s));editing=null}}},dismissButton={Link("取消"){editing=null}})
    }
}
