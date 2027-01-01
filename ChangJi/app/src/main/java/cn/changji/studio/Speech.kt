package cn.changji.studio

import android.content.Context
import android.media.*
import androidx.core.net.toUri
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.*
import kotlin.math.*

data class SpeechRange(val start:Long,val end:Long)
data class Caption(val start:Long,val end:Long,val text:String)
fun cutCaptions(clip:Clip,cut:Cut):List<Caption> = clip.captions.mapNotNull{
    val a=maxOf(it.start,cut.start);val b=minOf(it.end,cut.end)
    if(a>=b)null else Caption(a-cut.start,b-cut.start,it.text)
}
fun Project.voiceTimeline():List<SpeechRange>{
    var offset=0L
    val ranges=mutableListOf<SpeechRange>()
    for(cut in cuts){
        val c=clip(cut.source)!!
        if(sound&&originalVolume>0&&c.audio)for(v in c.speech){
            val a=maxOf(cut.start,v.start);val b=minOf(cut.end,v.end)
            if(a<b)ranges.add(SpeechRange(a-cut.start+offset,b-cut.start+offset))
        }
        offset+=cut.length
    }
    return ranges
}
fun duckGain(ms:Long,voices:List<SpeechRange>):Float{
    var amount=0f
    for(v in voices){
        if(v.start>ms+120)break
        if(v.end+350<ms)continue
        amount=max(amount,when{
            ms<v.start->1f-(v.start-ms)/120f
            ms>v.end->1f-(ms-v.end)/350f
            else->1f
        })
    }
    return 1f-.645f*amount.coerceIn(0f,1f)
}

// 以 20 毫秒单声道帧做能量和过零率筛选，仅作为可试听关闭的声音提示。
class SpeechProbe{
    val ranges=mutableListOf<SpeechRange>()
    private var clock=0L
    private var previous=0
    private var square=0.0
    private var crossings=0
    private var count=0
    private var active=0
    fun accept(value:Int,ms:Long){
        if(count==0)clock=ms
        square+=value.toDouble()*value
        if((value>=0)!=(previous>=0))crossings++
        previous=value;count++
        if(count<320)return
        val rms=sqrt(square/count)
        active=if(rms>400 && crossings in 3..110)active+1 else 0
        if(active>=3){
            val start=maxOf(0,clock-40)
            val last=ranges.lastOrNull()
            if(last!=null&&start<=last.end+200)ranges[ranges.lastIndex]=last.copy(end=ms+1)
            else ranges.add(SpeechRange(start,ms+1))
        }
        count=0;square=0.0;crossings=0
    }
}

suspend fun readSpeech(ctx:Context,c:Clip,from:Long,to:Long,consume:(Int,Long)->Unit)=withContext(Dispatchers.IO){
    require(c.audio&&from>=0&&to>from&&to<=c.duration)
    val ex=MediaExtractor()
    try{
        ex.setDataSource(ctx,c.uri.toUri(),null)
        val idx=(0 until ex.trackCount).first{ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/")==true}
        val format=ex.getTrackFormat(idx)
        ex.selectTrack(idx)
        ex.seekTo(from*1000,MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val codec=MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try{
            codec.configure(format,null,null,0);codec.start()
            var eof=false
            val info=MediaCodec.BufferInfo()
            var stall=0
            var next=0L
            while(true){
                ensureActive()
                if(!eof){
                    val input=codec.dequeueInputBuffer(10000)
                    if(input>=0){
                        val pts=ex.sampleTime
                        val size=if(pts<0||pts>=to*1000)-1 else ex.readSampleData(codec.getInputBuffer(input)!!,0)
                        eof=size<0
                        codec.queueInputBuffer(input,0,max(0,size),max(0L,pts),if(eof)MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        if(!eof)ex.advance()
                    }
                }
                val out=codec.dequeueOutputBuffer(info,10000)
                if(out<0){check(++stall<500);continue}
                stall=0
                try{
                    if(info.size>0){
                        val fmt=codec.getOutputFormat(out)
                        val channels=fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        val rate=fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        require(fmt.getInteger(MediaFormat.KEY_PCM_ENCODING,2)==AudioFormat.ENCODING_PCM_16BIT)
                        val pcm=codec.getOutputBuffer(out)!!.order(ByteOrder.LITTLE_ENDIAN)
                        var j=0
                        while(pcm.remaining()>=channels*2){
                            val us=info.presentationTimeUs+(j++)*1000000L/rate
                            var value=0
                            repeat(channels){value+=pcm.short.toInt()}
                            if(us<from*1000||us>=to*1000)continue
                            val sample=(us-from*1000)*16/1000
                            if(sample>=next){
                                next=sample+1
                                consume(value/channels,us/1000)
                            }
                        }
                    }
                }finally{codec.releaseOutputBuffer(out,false)}
                if(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0)break
            }
        }finally{codec.release()}
    }finally{ex.release()}
}

suspend fun audioWav(ctx:Context,c:Clip,cut:Cut):ByteArray{
    require(cut.length<=60000)
    val data=ByteArrayOutputStream()
    var maxAmplitude=0
    readSpeech(ctx,c,cut.start,cut.end){sample,_->
        data.write(sample and 255);data.write(sample shr 8 and 255)
        maxAmplitude=max(maxAmplitude,abs(sample))
    }
    require(maxAmplitude>80&&data.size()>0){"未检测到可用声音"}
    val header=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    header.put("RIFF".toByteArray()).putInt(data.size()+36).put("WAVEfmt ".toByteArray()).putInt(16)
        .putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
        .put("data".toByteArray()).putInt(data.size())
    return header.array()+data.toByteArray()
}
