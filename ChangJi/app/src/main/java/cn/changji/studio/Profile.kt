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

import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import androidx.compose.ui.text.input.PasswordVisualTransformation
import java.util.Base64
import android.graphics.BitmapFactory

@Composable fun Profile(vm:Studio){
    val ctx=LocalContext.current
    val p=vm.project
    var clear by remember{mutableStateOf(false)}
    Form{
        Sheet{
            Icon(Icons.Default.AccountCircle,null,Modifier.size(45.dp),tint=Rust)
            Heading("本机使用")
            Text("当前草稿 · "+p.title)
            Hint("无需账号即可拍摄、剪辑与导出。")
            Primary("管理草稿"){vm.refresh();vm.page=Page.PROJECTS}
        }
        Sheet{
            RowLine{Text("暖纸主题");Switch(vm.warm,{vm.warm=it;vm.store.prefs.edit{putBoolean("warm",vm.warm)}})}
            Link("相机与麦克风权限"){ctx.startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS,("package:"+ctx.packageName).toUri()))}
            Link("分析授权与用量"){vm.page=Page.SETTINGS}
            Link("清理临时画面"){vm.clearCache();vm.say("已清理临时画面，保留全部草稿")}
            Link("清除应用内数据"){clear=true}
        }
        Heading("场记 "+BuildConfig.VERSION_NAME)
        Hint("原片、草稿和剪辑保存在本机。导入保留系统读取授权，复制前会询问。拍摄时可选择关闭麦克风，听写只使用本机中文服务。")
        Hint("云端按授权接收文字和选段摘要，静帧与转写音频每次单独确认。切换模式不会自动发送，撤回后停止后续请求。卸载前请导出重要作品。")
    }
    if(clear)Ask("清除全部本机数据？","将永久删除所有草稿、应用内录制原片、私有副本和授权。相册原件和导出成片保留。","确认清除",{clear=false}){vm.erase()}
}
@Composable fun Projects(vm:Studio){
    var delete by remember{mutableStateOf<Draft?>(null)}
    Form{
        Primary("新建空白草稿",enabled=!vm.finalizing&&!vm.importing){vm.activate(Project())}
        vm.drafts.forEach{row->
            Sheet{
                Text(row.title+if(row.id==vm.project.id)" · 当前" else "",fontWeight=FontWeight.Bold)
                Hint(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(row.updated)))
                RowLine{Link("打开"){vm.open(row)};Link("删除"){delete=row}}
            }
        }
    }
    delete?.let{row->Ask("删除「"+row.title+"」？","草稿及其私有原片将无法恢复。相册原件和导出作品保留。","删除",{delete=null}){vm.drop(row.id)}}
}
@Composable fun Settings(vm:Studio){
    val p=vm.project
    var endpoint by remember{mutableStateOf(vm.gateway)}
    var provider by remember{mutableStateOf(vm.provider)}
    var keep by remember{mutableStateOf(vm.retention)}
    var voice by remember{mutableStateOf(vm.voiceEnabled)}
    var key by remember{mutableStateOf(vm.token)}
    val configured=endpoint.startsWith("https://")&&provider.isNotBlank()&&keep.isNotBlank()&&key.isNotBlank()
    Form{
        BoxNote("默认本机处理。仅使用你信任且已核实隐私政策的服务。未配置时仍可手动选片。")
        Text("本草稿已提交规划 "+p.planCalls+"/3 次，图片 "+p.imageCalls+"/3 批，排序 "+p.orderCalls+"/2 次，预计 "+p.bytes/1000+" / 3000 KB")
        Sheet{
            Field("团队网关 HTTPS 地址",endpoint,180){endpoint=it.trim()}
            Field("接收服务方与模型",provider,80){provider=it}
            Field("已核实的保存期限",keep){keep=it}
            OutlinedTextField(key,{key=it.trim()},label={Text("短期访问凭据，仅本次会话")},modifier=Modifier.fillMaxWidth(),singleLine=true,visualTransformation=PasswordVisualTransformation())
        }
        RowLine{Text("显示语音转写入口");Switch(voice,{voice=it})}
        Hint("仅已核实语音服务、报价和用量限制时开启。每次单独确认，最多 60 秒。本项目已提交 "+p.speechCalls+" / 3 次。")
        Hint("每次请求携带随机项目编号及版本。允许后，生成或更新清单会发送拍摄原文、场合、重点和时长，用于推荐镜头。图片另行逐批确认。请勿输入供应商密钥。")
        Primary("保存并允许本项目文字分析",enabled=configured){
            vm.cancelNetwork()
            vm.voiceEnabled=voice;vm.gateway=endpoint;vm.provider=provider;vm.retention=keep;vm.token=key
            vm.store.prefs.edit{putString("gateway",endpoint);putString("provider",provider);putString("retention",keep)}
            vm.change(p.copy(textConsent=true,grant=vm.serviceId()),false);vm.back()
        }
        Link(if(p.textConsent)"撤回授权并清空会话凭据" else "继续仅在本机使用"){
            vm.cancelNetwork();vm.voiceEnabled=false;vm.token="";vm.change(p.copy(textConsent=false,grant=""),false);vm.back()
        }
    }
}
@Composable fun Review(vm:Studio){
    val p=vm.project
    val scope=rememberCoroutineScope()
    var frames by remember{mutableStateOf(listOf<Sample>())}
    var active by remember{mutableStateOf(setOf<String>())}
    var loading by remember{mutableStateOf(false)}
    val selected=frames.filter{it.frameId in active}
    Form{
        BoxNote("最多两段，每段从所选的 15 秒内抽取至多三张关键帧。点图片取消选择。仅发送获准画面、待选镜头名称、时间、匿名编号和版本信息。")
        if(!vm.hasGrant())Link("配置服务并授权文字"){vm.page=Page.SETTINGS}
        else Hint("接收方 "+vm.provider+" · 保存期限 "+vm.retention)
        p.clips.filter{it.available&&it.id !in p.excluded}.forEach{c->
            val chosen=frames.any{it.assetId==c.id}
            var offset by remember(c.id){mutableLongStateOf(0)}
            RowLine{
                Thumb(c,Modifier.size(52.dp))
                Text(c.name,Modifier.weight(1f).padding(start=10.dp))
                Link(if(chosen)"移除" else "取样"){
                    if(chosen){frames=frames.filterNot{it.assetId==c.id}}
                    else if(!loading&&frames.distinctBy{it.assetId}.size<2){
                        loading=true
                        scope.launch{
                            val from=offset
                            val samples=withContext(Dispatchers.IO){runCatching{sample(vm.app,c,from)}.getOrDefault(emptyList())}
                            if(samples.isEmpty())vm.say("抽帧失败，请手动选片")
                            frames+=samples;active+=samples.map{it.frameId};loading=false
                        }
                    }else vm.say("请等待取样完成，每次最多选择两段")
                }
            }
            if(c.duration>15000&&!chosen){
                Hint("取样范围 "+clock(offset)+" 至 "+clock(offset+15000))
                Slider(offset.toFloat(),{offset=it.toLong().coerceAtMost(c.duration-15000)},
                    enabled=!loading,valueRange=0f..(c.duration-15000).toFloat())
            }
        }
        if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
        frames.forEach{f->
            val image=remember(f){val bytes=Base64.getDecoder().decode(f.jpeg);BitmapFactory.decodeByteArray(bytes,0,bytes.size).asImageBitmap()}
            RowLine{
                Image(image,"待确认画面",Modifier.size(112.dp).clickable{active=if(f.frameId in active)active-f.frameId else active+f.frameId})
                Text(clock(f.ptsMs))
                Checkbox(f.frameId in active,{active=if(it)active+f.frameId else active-f.frameId})
            }
        }
        val bytes=if(p.textConsent&&selected.isNotEmpty())payload(p,selected).toByteArray().size else 0
        Primary("允许本批 "+selected.size+" 张 · 约 "+(bytes+999)/1000+" KB",enabled=!loading&&selected.isNotEmpty()&&vm.hasGrant()){
            vm.request(selected);vm.tab(Page.LIST)
        }
        Link("不发图片，仅用文字规划"){vm.request();vm.tab(Page.LIST)}
        Link("返回手动选片"){vm.tab(Page.LIST)}
    }
}
