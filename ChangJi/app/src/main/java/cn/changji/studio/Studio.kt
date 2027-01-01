package cn.changji.studio
import androidx.core.net.toUri
import androidx.core.content.edit

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.io.File

enum class Page { CAMERA, NOTES, LIST, LIBRARY, PLAYER, EDIT, PREVIEW, EXPORT, PROFILE, PROJECTS, REVIEW, SETTINGS }
class Studio(val app:Application):AndroidViewModel(app){
    val store=Store(app)
    var agreed by mutableStateOf(store.prefs.getBoolean("agreed",false))
    var warm by mutableStateOf(store.prefs.getBoolean("warm",false))
    var ready by mutableStateOf(false)
    var project by mutableStateOf(Project())
        private set
    var drafts by mutableStateOf(listOf<Draft>())
    var page by mutableStateOf(Page.CAMERA)
    var target by mutableStateOf<String?>(null)
    var replace by mutableStateOf<String?>(null)
    var active by mutableStateOf<String?>(null)
    var returning by mutableStateOf(Page.LIBRARY)
    var editBack by mutableStateOf(Page.LIBRARY)
    var last by mutableStateOf<String?>(null)
    var recording by mutableStateOf(false)
    var finalizing by mutableStateOf(false)
    var importing by mutableStateOf(false)
    var pendingCopies by mutableStateOf(listOf<Uri>())
    val needsCopy:Uri? get()=pendingCopies.firstOrNull()
    var undo by mutableStateOf<Project?>(null)
    var selected by mutableIntStateOf(0)
    var message by mutableStateOf<String?>(null)
    var pending by mutableStateOf<Idea?>(null)
    var exportState by mutableStateOf<String?>(null)
    var exported by mutableStateOf<Uri?>(null)
    var exportJob:Job?=null
    var voiceEnabled by mutableStateOf(false)
    var token by mutableStateOf("")
    var gateway by mutableStateOf(store.prefs.getString("gateway","")?:"")
    var provider by mutableStateOf(store.prefs.getString("provider","")?:"")
    var retention by mutableStateOf(store.prefs.getString("retention","")?:"")
    var proposed by mutableStateOf(listOf<Cut>())
    var suggestions by mutableStateOf(listOf<Shot>())
    var matches by mutableStateOf(listOf<Match>())
    var networkJob:Job?=null
    var busy by mutableStateOf(false)
    var unsaved by mutableStateOf(false)
    var seek by mutableLongStateOf(0)
    var proof by mutableStateOf<Long?>(null)
    val notices=Channel<String>(Channel.BUFFERED)
    private val writes=Channel<()->Unit>(Channel.UNLIMITED)
    private val checks=Channel<Pair<String,Clip>>(Channel.UNLIMITED)
    private var epoch=0
    init{
        // Closing the channel drains already enqueued edits before closing the database.
        CoroutineScope(Dispatchers.IO).launch{
            try{
                for(save in writes)try{save()}catch(e:Exception){
                    viewModelScope.launch{ready=true;say("本机写入失败，请检查存储空间")}
                }
            }finally{store.close()}
        }
        viewModelScope.launch{
            for((id,c) in checks){
                if(id!=project.id||!ready)continue
                val q=withContext(Dispatchers.IO){quality(app,c)}
                if(ready&&project.id==id&&project.clip(c.id)?.uri==c.uri){
                    change(project.copy(clips=project.clips.map{if(it.id==c.id)it.copy(quality=q)else it}),false)
                }
            }
        }
        viewModelScope.launch{
            try{
                withContext(Dispatchers.IO){
                    runCatching{cleanPending(app)}
                    if(!store.retryDeletes())say("部分已删除文件尚未清理，将在下次启动重试")
                }
                val rows=withContext(Dispatchers.IO){store.dao.list()}
                drafts=rows
                val row=rows.find{it.id==store.prefs.getString("active","")}?:rows.firstOrNull()
                if(row!=null)activate(withContext(Dispatchers.IO){store.load(row)})
            }catch(e:Exception){say("上次草稿暂时无法读取，请在「我的」检查草稿")}
            ready=true
        }
    }
    override fun onCleared(){
        writes.close()
        checks.close()
        super.onCleared()
    }
    fun say(text:String){notices.trySend(text)}
    fun persist(){
        val value=project
        writes.trySend{store.save(value)}
    }
    fun change(next:Project,edit:Boolean=true,deleted:Clip?=null){
        if(next.id!=project.id)return
        if(edit){
            proposed=emptyList()
            undo=project;exported=null
            if(next.shots!=project.shots||next.clips.map{it.id}!=project.clips.map{it.id}||next.idea!=project.idea)cancelNetwork()
        }
        val prev=project
        project=next.copy(revision=prev.revision+if(edit)1 else 0,
            inputRev=prev.inputRev+if(next.idea!=prev.idea)1 else 0,
            planRev=prev.planRev+if(next.shots!=prev.shots)1 else 0,
            modeEpoch=prev.modeEpoch+if(next.performance!=prev.performance)1 else 0,
            consentRev=prev.consentRev+if(next.textConsent!=prev.textConsent||next.grant!=prev.grant)1 else 0)
        if(deleted==null)persist() else{
            val value=project
            writes.trySend{store.saveRemoval(value,deleted);finishDeletes()}
        }
    }
    private fun finishDeletes(){
        if(!store.retryDeletes())say("部分文件仍待清理，下次启动将重试")
        store.releaseUnused()
    }
    fun rollback(){
        val prev=undo?:return
        change(project.undoEdit(prev))
        pending=null
        undo=null
    }
    fun activate(p:Project){
        cancelNetwork()
        project=p
        undo=null;last=null;active=null;pending=null;pendingCopies=emptyList();selected=0;exported=null;voiceEnabled=false
        store.prefs.edit{putString("active",p.id)}
        tab(Page.CAMERA)
        persist()
        p.clips.filter{it.quality=="待检查" && it.available}.forEach{checks.trySend(p.id to it)}
    }
    fun refresh(){
        writes.trySend{
            val rows=store.dao.list()
            viewModelScope.launch{drafts=rows}
        }
    }
    fun open(row:Draft){
        if(finalizing||importing){say("请等本次保存完成");return}
        ready=false
        writes.trySend{
            val p=runCatching{store.load(store.dao.list().first{it.id==row.id})}.getOrNull()
            viewModelScope.launch{
                if(p!=null)activate(p) else say("草稿无法打开")
                ready=true
            }
        }
    }
    fun drop(id:String){
        if(finalizing||importing)return say("请等本次保存完成")
        if(project.id==id)activate(Project())
        writes.trySend{store.deleteDrafts(listOf(id));finishDeletes()}
        refresh()
    }
    fun erase(){
        if(finalizing||importing)return say("请等本次保存完成")
        cancelNetwork()
        exportJob?.cancel()
        ready=false
        writes.trySend{
            store.deleteDrafts(store.dao.list().map{it.id});finishDeletes()
            store.prefs.edit(commit=true){clear()}
            clearCache()
            viewModelScope.launch{
                token="";voiceEnabled=false;gateway="";retention="";provider="";warm=false;drafts=emptyList()
                project=Project();pending=null;undo=null;last=null;active=null;agreed=false;ready=true
                tab(Page.CAMERA)
            }
        }
    }
    fun clearCache(){File(app.cacheDir,"frames").deleteRecursively()}
    fun tab(p:Page){
        if(recording||exportState!=null)return
        target=null;replace=null;proof=null;seek=0
        page=if(p==Page.LIST&&project.shots.isEmpty())Page.NOTES else p
    }
    fun back(){
        if(recording||exportState!=null)return
        when(page){
            Page.PLAYER->{
                if(returning==Page.LIST)tab(Page.LIST)
                else{page=returning;proof=null;seek=0}
            }
            Page.EDIT->page=editBack
            Page.EXPORT->page=Page.PREVIEW
            Page.PROJECTS,Page.SETTINGS->tab(Page.PROFILE)
            Page.REVIEW->tab(Page.LIST)
            Page.LIBRARY->tab(if(replace!=null)Page.PREVIEW else if(target!=null)Page.LIST else Page.CAMERA)
            Page.NOTES,Page.PREVIEW->tab(if(project.shots.isEmpty())Page.CAMERA else Page.LIST)
            else->tab(Page.CAMERA)
        }
    }
    fun plan(idea:Idea,shots:List<Shot> = Planner.suggest(idea)){
        change(project.replan(idea,shots))
        pending=null
        tab(Page.LIST)
    }
    fun play(c:Clip,from:Page=page,time:Long=0){
        if(!c.available)return say("原片访问已失效，请重新导入")
        active=c.id;returning=from;seek=time;page=Page.PLAYER
    }
    fun edit(c:Clip){active=c.id;editBack=page;page=Page.EDIT}
    fun choose(cut:Cut){
        val shot=target
        val next=runCatching{project.select(cut.copy(tasks=cut.tasks+listOfNotNull(shot),evidence=proof?:cut.evidence),replace)}
            .getOrElse{return say(it.message?:"无法选择")}
        change(next)
        selected=next.cuts.indexOfFirst{it.source==cut.source&&it.start<=cut.start&&it.end>=cut.end}.coerceAtLeast(0)
        if(shot!=null)tab(Page.LIST)else tab(Page.PREVIEW)
        last=null
    }
    fun delete(c:Clip){
        val p=runCatching{project.removeClip(c.id)}.getOrElse{return say(it.message?:"无法删除")}
        change(p,deleted=c);undo=null;last=null
        tab(Page.LIBRARY)
    }
    private fun add(c:Clip){
        change(project.copy(clips=listOf(c)+project.clips),false)
        checks.trySend(project.id to c)
    }
    fun finish(file:File,shot:String?,filter:Int,sticker:String,problem:Boolean){
        recording=false;finalizing=true
        val p=project
        viewModelScope.launch{
            try{
                val title=p.shots.find{it.id==shot}?.name?:"现场片段 "+(p.clips.size+1)
                val c=withContext(Dispatchers.IO){inspect(app,Uri.fromFile(file),title,true)}
                    .copy(filter=filter,sticker=sticker,group=p.title,note=if(problem)"录制中断，请核对" else "")
                if(project.id==p.id){
                    add(c);last=c.id
                    if(shot!=null&&page==Page.CAMERA){target=shot;play(c,Page.CAMERA)}
                    if(problem)say("已找回可读片段，请检查结尾")
                }
            }catch(e:Exception){say("片段未能正常保存，请检查空间后重拍")}
            finally{finalizing=false}
        }
    }
    fun import(uris:List<Uri>,copy:Boolean=false){
        if(uris.isEmpty()||importing)return
        val id=project.id
        importing=true
        viewModelScope.launch{
            try{
                for(uri in uris){
                    if(project.id!=id)break
                    val prior=project.clips.find{it.uri==uri.toString()}
                    if(prior?.available==true){say("素材已在库中");continue}
                    try{
                        val index=project.clips.size+1
                        val c=withContext(Dispatchers.IO){
                            val source=if(copy){
                                val dest=File(store.dir(id),uid()+".mp4")
                                try{
                                    app.contentResolver.openInputStream(uri)!!.use{input->dest.outputStream().use{input.copyTo(it)}}
                                    Uri.fromFile(dest)
                                }catch(e:Exception){dest.delete();throw e}
                            }else{
                                app.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                uri
                            }
                            inspect(app,source,"相册片段 $index",copy)
                        }
                        if(project.id==id){
                            if(prior!=null&&project.clip(prior.id)!=null&&prior.duration==c.duration&&prior.audio==c.audio){
                                val restored=project.clip(prior.id)!!.copy(uri=c.uri,owned=c.owned,available=true,quality="待检查",assetRev=prior.assetRev+1)
                                cancelNetwork()
                                change(project.copy(clips=project.clips.map{if(it.id==restored.id)restored else it}))
                                undo=null
                                checks.trySend(id to restored)
                                say("已恢复素材访问，请回看确认选段")
                            }else{
                                add(c.copy(group=project.title))
                                if(prior!=null)say("素材信息有变化，已单独导入，请手动换片")
                            }
                        }
                    }catch(e:SecurityException){if(!copy)pendingCopies=pendingCopies+uri else say("未获访问权限，请重选")}
                    catch(e:Exception){say("无法导入，请检查格式或存储空间")}
                }
                if(page==Page.CAMERA)page=Page.LIBRARY
            }finally{importing=false}
        }
    }
    fun cancelNetwork(){
        proposed=emptyList();epoch++;networkJob?.cancel();networkJob=null;busy=false;suggestions=emptyList();matches=emptyList()
    }
    fun serviceId()=listOf(gateway,provider,retention).joinToString("\u0000")
    fun hasGrant()=project.textConsent&&project.grant==serviceId()&&token.isNotBlank()
    fun request(frames:List<Sample> = emptyList(),order:Boolean=false){
        val p=project
        if(busy)return
        if(!hasGrant()||gateway.isBlank()||provider.isBlank()||retention.isBlank()||token.isBlank())
            return say("请在我的 → 分析授权中配置服务并允许文字")
        val images=frames.isNotEmpty()
        if(images&&!p.performance)return say("请先选择性能模式")
        val body=runCatching{if(order)orderPayload(p)else payload(p,frames)}.getOrElse{return say("本批数据不符合发送条件")}
        val bytes=body.toByteArray().size
        if((if(order)p.orderCalls+1 else if(images)p.imageCalls else p.planCalls)>=3||p.bytes+bytes>3000000)
            return say("本项目分析额度已用完，仍可手动选片")
        change(p.copy(orderCalls=p.orderCalls+if(order)1 else 0,planCalls=p.planCalls+if(images||order)0 else 1,imageCalls=p.imageCalls+if(images)1 else 0,bytes=p.bytes+bytes),false)
        cancelNetwork()
        val generation=epoch
        val endpoint=gateway
        val credential=token
        busy=true
        networkJob=viewModelScope.launch{
            try{
                val result=ask(endpoint,credential,images,body,order)
                if(generation!=epoch||p.id!=project.id||p.revision!=project.revision||!project.textConsent)return@launch
                if(order){
                    val resultOrder=validateOrder(p,result)
                    if(resultOrder==p.cuts)say("建议与当前顺序相同")else proposed=resultOrder
                    return@launch
                }
                if(images)matches=validateMatches(p,frames,result)
                else suggestions=validateShots(result)
                say(if(matches.isEmpty()&&suggestions.isEmpty())"没有可靠建议，请手动选择" else "建议已到，请在场记中核对")
            }catch(e:Exception){if(generation==epoch)say(analysisError(e)+"，继续使用本机清单")}
            finally{if(generation==epoch)busy=false}
        }
    }
}
