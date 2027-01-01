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

import java.util.Base64
import com.google.gson.Gson
import com.google.gson.JsonObject

fun timedCaptions(data:JsonObject,cut:Cut):List<Caption>{
    val result=data.getAsJsonArray("segments").take(100).map{
        val x=it.asJsonObject
        val a=x["startMs"].asLong
        val b=x["endMs"].asLong
        val text=x["text"].asString.trim()
        require(a>=0 && b>a && b<=cut.length && text.length in 1..160)
        Caption(cut.start+a,cut.start+b,text)
    }
    require(result.zipWithNext().all{it.first.end<=it.second.start})
    return result
}

@Composable fun CaptionDialog(vm:Studio,c:Clip,cut:Cut,close:()->Unit){
    val scope=rememberCoroutineScope()
    var words by remember{mutableStateOf(c.captions.filter{it.start<cut.end&&it.end>cut.start})}
    var bytes by remember{mutableStateOf<ByteArray?>(null)}
    var busy by remember{mutableStateOf(false)}
    var status by remember{mutableStateOf("")}
    val p=vm.project
    val ctx=LocalContext.current
    AlertDialog(onDismissRequest=close,title={Text("本段字幕")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Hint("仅编辑选段中的字幕，时间绑定到原片。保存后请试听复核。")
            words.forEachIndexed{i,w->
                Text(clock(w.start)+" – "+clock(w.end))
                Field("字幕 "+(i+1),w.text,160){value->words=words.mapIndexed{j,line->if(i==j)line.copy(text=value)else line}}
                Link("移除这句"){words=words.filterIndexed{j,_->j!=i}}
            }
            if(words.isEmpty())Link("添加本段说明"){words=listOf(Caption(cut.start,cut.end,""))}
            if(status.isNotBlank())Text(status,color=Rust)
            val wav=bytes
            when{
                busy->LinearProgressIndicator(Modifier.fillMaxWidth())
                !c.audio->Hint("该片段没有音轨。")
                cut.length>60000->Hint("自动听写每次最多 60 秒，先裁剪选段再试。")
                !vm.hasGrant()||!vm.voiceEnabled->Hint("自动转写未配置。你可以直接添加说明。")
                p.speechCalls>=3->Hint("本项目三次转写额度已用完。")
                wav==null->Link("在本机准备普通话音频"){
                    scope.launch{
                        busy=true
                        try{bytes=audioWav(ctx,c,cut);status=""}
                        catch(e:Exception){status="没有可读取的声音，保留已有字幕。"}
                        finally{busy=false}
                    }
                }
                else->{
                    BoxNote("仅本次发送原片 "+clock(cut.start)+" 至 "+clock(cut.end)+" 的声音，约 "+((wav.size*4/3+1023)/1024)+" KB。接收方 "+vm.provider+"，用于普通话转写，保存期限 "+vm.retention+"。返回文字后需手动保存。")
                    Link("允许本次发送声音"){
                        scope.launch{
                            busy=true
                            val rev=p.revision
                            try{
                                val data=Gson().toJson(envelope(p)+mapOf("assetId" to c.id,"assetRev" to c.assetRev,
                                    "durationMs" to cut.length,"wav" to Base64.getEncoder().encodeToString(wav)))
                                vm.change(p.copy(speechCalls=p.speechCalls+1),false)
                                val answer=ask(vm.gateway,vm.token,false,data,voice=true)
                                check(vm.project.id==p.id&&vm.project.revision==rev&&vm.hasGrant())
                                val lines=timedCaptions(answer,cut)
                                if(lines.isEmpty())status="没有辨认出语句。" else {words=lines;status="请核对识别结果并保存。"}
                            }catch(e:Exception){status="服务不可用或转写失败，已有文字仍保留。"}
                            finally{busy=false;bytes=null}
                        }
                    }
                }
            }
        }
    },confirmButton={Link("保存"){
        if(!busy){
            val before=c.captions.filter{it.end<=cut.start||it.start>=cut.end}
            val next=(before+words.filter{it.text.isNotBlank()}).sortedBy{it.start}
            vm.change(p.copy(clips=p.clips.map{if(it.id==c.id)it.copy(captions=next)else it}))
            close()
        }
    }},dismissButton={Link("取消",close)})
}
