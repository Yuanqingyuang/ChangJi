@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package cn.changji.studio
import androidx.core.net.toUri
import androidx.core.content.edit

import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import android.text.SpannableString
import android.text.style.*
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.media3.common.*
import androidx.media3.common.audio.*
import androidx.media3.effect.*
import androidx.media3.transformer.*
import kotlinx.coroutines.*
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private fun label(text:String,y:Float,width:Int):TextOverlay{
    val words=SpannableString(" "+text.take(22)+" ")
    words.setSpan(ForegroundColorSpan(Color.WHITE),0,words.length,33)
    words.setSpan(BackgroundColorSpan(0x940e0b08.toInt()),0,words.length,33)
    val scale=width/1080f*minOf(1.3f,22f/words.length)
    return TextOverlay.createStaticTextOverlay(words,StaticOverlaySettings.Builder()
        .setBackgroundFrameAnchor(0f,y).setScale(scale,scale).build())
}
private fun volume(amount:Float):List<AudioProcessor>{
    if(amount==1f)return emptyList()
    return listOf(ChannelMixingAudioProcessor().apply{
        for(n in 1..8)putChannelMixingMatrix(ChannelMixingMatrix.createForConstantGain(n,n).scaleBy(amount))
    })
}
fun composition(p:Project,width:Int):Composition{
    require(p.cuts.isNotEmpty()&&!p.invalid())
    val clips=p.cuts.map{cut->
        val c=p.clip(cut.source)!!
        val item=MediaItem.Builder().setUri(c.uri).setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder().setStartPositionMs(cut.start)
                .setEndPositionMs(if(cut.end==c.duration)C.TIME_END_OF_SOURCE else cut.end).build()).build()
        val effects=mutableListOf<Effect>(Presentation.createForWidthAndHeight(width,width*16/9,Presentation.LAYOUT_SCALE_TO_FIT))
        when(c.filter){
            1->effects+=RgbAdjustment.Builder().setRedScale(1.1f).setBlueScale(.84f).build()
            2->effects+=RgbFilter.createGrayscaleFilter()
        }
        val labels=mutableListOf<TextureOverlay>()
        if(p.caption&&p.title.isNotBlank())labels+=label(p.title,-.76f,width)
        if(c.sticker.isNotBlank())labels+=label(c.sticker,.74f,width)
        val subtitles=cutCaptions(c,cut)
        if(subtitles.isNotEmpty()){
            val cache=subtitles.map{it to label(it.text,-.52f,width).getText(0)}
            val blank=SpannableString(" ")
            labels+=object:TextOverlay(){
                override fun getText(presentationTimeUs:Long):SpannableString{
                    val ms=presentationTimeUs/1000
                    return cache.firstOrNull{ms>=it.first.start&&ms<it.first.end}?.second?:blank
                }
                override fun getOverlaySettings(presentationTimeUs:Long)=StaticOverlaySettings.Builder()
                    .setBackgroundFrameAnchor(0f,-.52f).setScale(width/1080f,width/1080f).build()
            }
        }
        if(labels.isNotEmpty())effects+=OverlayEffect(labels)
        EditedMediaItem.Builder(item).setDurationUs(c.duration*1000).setRemoveAudio(!p.sound)
            .setEffects(Effects(if(p.sound&&c.audio)volume(p.originalVolume) else emptyList(),effects)).build()
    }
    val audio=p.sound&&p.cuts.any{p.clip(it.source)!!.audio}
    val sequences=mutableListOf(if(audio)EditedMediaItemSequence.withAudioAndVideoFrom(clips) else EditedMediaItemSequence.withVideoFrom(clips))
    if(p.music!=null){
        val voices=p.voiceTimeline()
        val processors=if(p.ducking&&voices.isNotEmpty()){
            listOf(GainProcessor(object:GainProcessor.GainProvider{
                override fun getGainFactorAtSamplePosition(position:Long,rate:Int):Float=
                    p.musicVolume*duckGain(position*1000/rate,voices)
                override fun isUnityUntil(position:Long,rate:Int)=C.TIME_UNSET
            }))
        }else volume(p.musicVolume)
        val music=EditedMediaItem.Builder(MediaItem.fromUri(p.music)).setRemoveVideo(true)
            .setEffects(Effects(processors,emptyList())).build()
        sequences+=EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO)).addItem(music).setIsLooping(true).build()
    }
    return Composition.Builder(sequences)
        .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL).build()
}

private suspend fun render(ctx:Context,p:Project,width:Int,file:File,report:(Int)->Unit)=suspendCancellableCoroutine<Unit>{cont->
    val engine=Transformer.Builder(ctx).setVideoMimeType(MimeTypes.VIDEO_H264)
        .setAudioMimeType(MimeTypes.AUDIO_AAC)
        .addListener(object:Transformer.Listener{
            override fun onCompleted(composition:Composition,exportResult:ExportResult){
                if(cont.isActive)cont.resume(Unit)
            }
            override fun onError(composition:Composition,exportResult:ExportResult,exportException:ExportException){
                if(cont.isActive)cont.resumeWithException(exportException)
            }
        }).build()
    val handler=Handler(Looper.getMainLooper())
    val poll=object:Runnable{
        override fun run(){
            if(!cont.isActive)return
            val holder=ProgressHolder()
            if(engine.getProgress(holder)==Transformer.PROGRESS_STATE_AVAILABLE)report(holder.progress)
            handler.postDelayed(this,400)
        }
    }
    engine.start(composition(p,width),file.absolutePath)
    handler.post(poll)
    cont.invokeOnCancellation{
        if(Looper.myLooper()==Looper.getMainLooper())engine.cancel() else handler.post{engine.cancel()}
    }
}

private val collection=MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
fun cleanPending(ctx:Context){
    val prefs=ctx.getSharedPreferences("local",0)
    prefs.getString("output",null)?.let{
        val uri=it.toUri()
        ctx.contentResolver.query(uri,arrayOf(MediaStore.Video.Media.IS_PENDING),null,null,null)?.use{cur->
            if(cur.moveToFirst()&&cur.getInt(0)==1)ctx.contentResolver.delete(uri,null,null)
        }
        prefs.edit{remove("output")}
    }
    File(ctx.cacheDir,"exports").listFiles()?.forEach{it.delete()}
}
private suspend fun publish(ctx:Context,file:File,p:Project,width:Int):Uri=withContext(Dispatchers.IO){
    MediaMetadataRetriever().use{r->
        r.setDataSource(file.absolutePath)
        fun data(k:Int)=r.extractMetadata(k)?.toLongOrNull()?:0L
        val w=data(18);val h=data(19);val rotate=data(24)%180!=0L
        check((if(rotate)h else w)==width.toLong() && (if(rotate)w else h)==width*16L/9)
        val tolerance=if(p.idea.goal.type==Limit.EXACT)34 else maxOf(400,60*p.cuts.size)
        check(kotlin.math.abs(data(9)-p.duration())<=tolerance)
        if(p.music!=null||p.sound&&p.cuts.any{p.clip(it.source)!!.audio})check(r.extractMetadata(16)=="yes")
    }
    val cr=ctx.contentResolver
    val prefs=ctx.getSharedPreferences("local",0)
    val values=ContentValues().apply{
        put(MediaStore.Video.Media.DISPLAY_NAME,"场记_"+System.currentTimeMillis()+".mp4")
        put(MediaStore.Video.Media.MIME_TYPE,"video/mp4")
        put(MediaStore.Video.Media.RELATIVE_PATH,"Movies/场记")
        put(MediaStore.Video.Media.IS_PENDING,1)
    }
    val dest=checkNotNull(cr.insert(collection,values))
    try{
        prefs.edit(commit=true){putString("output",dest.toString())}
        cr.openOutputStream(dest)!!.use{out->file.inputStream().use{input->
            val buffer=ByteArray(262144)
            while(true){ensureActive();val n=input.read(buffer);if(n<0)break;out.write(buffer,0,n)}
        }}
        ensureActive()
        check(cr.update(dest,ContentValues().apply{put(MediaStore.Video.Media.IS_PENDING,0)},null,null)==1)
        prefs.edit(commit=true){remove("output")}
        dest
    }catch(t:Throwable){cr.delete(dest,null,null);throw t}
}

fun Studio.export(width:Int){
    if(exportJob?.isActive==true)return
    val p=project
    if(p.invalid()||p.cuts.isEmpty())return say("请先替换失效素材")
    if(p.idea.goal.conflict(p.duration())!=null)return say("请先调整时长要求")
    exported=null;message=null
    exportJob=viewModelScope.launch{
        val file=File(File(app.cacheDir,"exports").apply{mkdirs()},uid()+".mp4")
        try{
            exportState="正在准备"
            render(app,p,width,file){exportState="正在合成 $it%"}
            check(project.id==p.id&&project.revision==p.revision)
            exportState="正在写入系统相册"
            exported=publish(app,file,p,width)
        }catch(e:CancellationException){say("已取消导出，剪辑仍保留")}
        catch(e:Exception){message="导出未完成，草稿已保留。请检查空间和素材，或尝试 720p。"+(if(e is ExportException)" 编码错误 "+e.errorCode else "")}
        finally{file.delete();exportState=null}
    }
}
