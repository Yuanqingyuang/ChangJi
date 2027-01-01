package cn.changji.studio
import androidx.core.net.toUri
import androidx.core.content.edit

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.TimeUnit
import com.google.gson.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class Sample(val assetId:String,val ptsMs:Long,val jpeg:String,val frameId:String=uid(),
    val windowStartMs:Long=0,val assetRev:Long=0)
data class Match(val shot:String,val clip:String,val ms:Long,val reason:String)

fun sample(ctx:Context,c:Clip,from:Long=0):List<Sample>{
    require(from in 0 until c.duration)
    val ex=MediaExtractor()
    return try{
        ex.setDataSource(ctx,c.uri.toUri(),null)
        val track=(0 until ex.trackCount).first{ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/")==true}
        ex.selectTrack(track)
        val span=minOf(c.duration-from,15000L)
        val times=(0..2).map{
            ex.seekTo(from*1000+span*it*400,MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            if(ex.sampleTime<from*1000)ex.seekTo(from*1000,MediaExtractor.SEEK_TO_NEXT_SYNC)
            if(ex.sampleTime<0)-1L else ex.sampleTime/1000
        }.distinct().filter{it in from until from+span}
        times.mapNotNull{ms->
            val im=frame(ctx,c,ms,320)?:return@mapNotNull null
            val out=ByteArrayOutputStream()
            im.compress(Bitmap.CompressFormat.JPEG,78,out);im.recycle()
            if(out.size()>60000)return@mapNotNull null
            Sample(c.id,ms,Base64.getEncoder().encodeToString(out.toByteArray()),windowStartMs=from,assetRev=c.assetRev)
        }
    }finally{ex.release()}
}
fun envelope(p:Project)=mutableMapOf<String,Any>("requestId" to uid(),"schemaVersion" to 2,
    "projectId" to p.id,"revision" to p.revision,"inputRev" to p.inputRev,"planRev" to p.planRev,
    "modeEpoch" to p.modeEpoch,"consentRev" to p.consentRev)
fun checkReply(sent:JsonObject,result:JsonObject){
    for(key in listOf("requestId","schemaVersion","projectId","revision","inputRev","planRev","modeEpoch","consentRev","assetId","assetRev")){
        if(sent.has(key))require(sent[key]==result[key]){"结果版本已改变"}
    }
}
private class Rejected(val status:Int):IOException()
fun analysisError(e:Exception)=when(e){
    is Rejected->when(e.status){401,403->"访问授权无效或已过期";429->"服务额度已用完";else->"服务暂不可用"}
    is java.io.InterruptedIOException->"分析超时"
    is IOException->"无法连接服务"
    else->"分析结果无效"
}
fun payload(p:Project,frames:List<Sample>):String{
    require(p.textConsent)
    require(frames.isEmpty()||p.performance)
    require(frames.groupBy{it.assetId}.let{g->g.size<=2&&g.values.all{it.size<=3}})
    require(frames.distinctBy{it.frameId}.size==frames.size)
    require(frames.groupBy{it.assetId}.values.all{group->group.distinctBy{it.windowStartMs}.size==1})
    require(frames.all{f->
        val c=p.clip(f.assetId)?:return@all false
        c.available&&c.assetRev==f.assetRev&&f.windowStartMs>=0&&f.ptsMs in f.windowStartMs until minOf(c.duration,f.windowStartMs+15000L)&&f.assetId !in p.excluded
    })
    val data=envelope(p)
    if(frames.isNotEmpty()){
        data["tasks"]=p.shots.filter{!it.skip&&p.chosen(it.id)==null}.map{mapOf("taskId" to it.id,"goal" to it.name)}
        data["frames"]=frames
    }else data["idea"]=p.idea
    return Gson().toJson(data)
}
private fun safe(s:String)=s.isNotBlank() && s.length<=100 && !Regex("身份|姓名|比分|获胜|人名|http|身份证|手机号").containsMatchIn(s)
fun validateMatches(p:Project,frames:List<Sample>,json:JsonObject):List<Match>{
    return json.getAsJsonArray("candidates").take(12).mapNotNull{v->runCatching{
        val x=v.asJsonObject
        val task=x["taskId"].asString
        val asset=x["assetId"].asString
        val evidence=x["frameIds"].asJsonArray.map{it.asString}
        val reason=x["reason"].asString
        require(evidence.isNotEmpty()&&safe(reason)&&p.clip(asset)?.available==true&&asset !in p.excluded)
        require(p.shots.any{it.id==task&&!it.skip}&&p.chosen(task)==null)
        val times=evidence.map{id->frames.first{it.frameId==id&&it.assetId==asset&&it.assetRev==p.clip(asset)?.assetRev}.ptsMs}
        Match(task,asset,times.first(),reason)
    }.getOrNull()}.distinct()
}
fun validateShots(json:JsonObject):List<Shot> =json.getAsJsonArray("tasks").take(12).mapNotNull{v->runCatching{
    val x=v.asJsonObject
    fun get(k:String)=x[k].asString.also{require(safe(it))}
    Shot(get("goal").take(26),get("stopCue"),get("shot").take(10),get("reason"))
}.getOrNull()}
fun orderPayload(p:Project):String{
    require(p.textConsent&&p.performance&&p.cuts.size>=2)
    val segments=p.cuts.map{c->mapOf("id" to c.id,"locked" to c.lock,"duration" to c.length,
        "goals" to p.shots.filter{it.id in c.tasks}.map{it.name})}
    return Gson().toJson(envelope(p)+mapOf("segments" to segments,"goal" to p.idea.goal))
}
fun validateOrder(p:Project,json:JsonObject):List<Cut>{
    val ids=json.getAsJsonArray("order").map{it.asString}
    require(ids.size==p.cuts.size && ids.toSet()==p.cuts.map{it.id}.toSet())
    val sorted=ids.map{id->p.cuts.first{it.id==id}}
    require(p.cuts.indices.all{i->!p.cuts[i].lock||sorted[i]==p.cuts[i]})
    return sorted
}
suspend fun ask(endpoint:String,key:String,images:Boolean,body:String,order:Boolean=false,voice:Boolean=false):JsonObject=suspendCancellableCoroutine{cont->
    val sent=JsonParser.parseString(body).asJsonObject
    val request=Request.Builder().url(endpoint.trimEnd('/')+if(voice)"/v1/transcribe" else if(order)"/v1/order" else if(images)"/v1/match" else "/v1/plan")
        .header("Authorization","Bearer $key").post(body.toRequestBody("application/json".toMediaType())).build()
    require(request.url.isHttps)
    val call=OkHttpClient.Builder().callTimeout(if(voice)30L else if(order)5L else if(images)8L else 3L,TimeUnit.SECONDS)
        .followRedirects(false).retryOnConnectionFailure(false).build().newCall(request)
    cont.invokeOnCancellation{call.cancel()}
    call.enqueue(object:Callback{
        override fun onFailure(call:Call,e:IOException){if(cont.isActive)cont.resumeWithException(e)}
        override fun onResponse(call:Call,response:Response){
            try{
                val result=response.use{
                    if(!it.isSuccessful)throw Rejected(it.code)
                    val src=it.body!!.source()
                    require(!src.request(65537))
                    JsonParser.parseString(src.readUtf8()).asJsonObject
                }
                checkReply(sent,result)
                if(cont.isActive)cont.resume(result)
            }catch(e:Exception){if(cont.isActive)cont.resumeWithException(e)}
        }
    })
}
