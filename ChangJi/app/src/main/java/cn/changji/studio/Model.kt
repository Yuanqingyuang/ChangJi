package cn.changji.studio

import java.util.UUID
import java.util.Locale

fun uid()=UUID.randomUUID().toString()
fun clock(ms:Long)=String.format(Locale.ROOT,"%02d:%02d.%01d",ms/60000,ms/1000%60,ms/100%10)
enum class Limit { AUTO, APPROX, MAX, EXACT }
data class Goal(val type:Limit=Limit.AUTO,val ms:Long=0){
    fun label()=when(type){
        Limit.AUTO->"按内容推荐"
        Limit.APPROX->"约 "+clock(ms)
        Limit.MAX->clock(ms)+" 以内"
        Limit.EXACT->"正好 "+clock(ms)
    }
    fun conflict(actual:Long):String? {
        val diff=actual-ms
        if(type==Limit.MAX && diff>0)return "超过上限 "+clock(diff)
        if(type!=Limit.EXACT||kotlin.math.abs(diff)<=33)return null
        return (if(diff<0)"还差 " else "超出 ")+clock(kotlin.math.abs(diff))
    }
}
data class Idea(val raw:String="",val topic:String="日常记录",val focus:String="现场氛围",val goal:Goal=Goal())
data class Shot(val name:String,val cue:String,val scale:String="中景",val reason:String="交代主体",
    val id:String=uid(),val skip:Boolean=false,val lock:Boolean=false,val repeatable:Boolean=true,val missing:Boolean=false,
    val manual:Boolean=false)
data class Clip(val uri:String,val name:String,val duration:Long,val audio:Boolean=true,
    val id:String=uid(),val group:String="",val tags:String="",val note:String="",val quality:String="待检查",
    val speech:List<SpeechRange> = emptyList(),val captions:List<Caption> = emptyList(),
    val owned:Boolean=false,val filter:Int=0,val sticker:String="",val available:Boolean=true,val assetRev:Long=0)
data class Cut(val source:String,val start:Long,val end:Long,val tasks:Set<String> = emptySet(),
    val lock:Boolean=false,val id:String=uid(),val evidence:Long?=null) {
    val length:Long get()=end-start
}
data class Project(
    val id:String=uid(),val title:String="我的短片",val idea:Idea=Idea(),
    val shots:List<Shot> = emptyList(),val original:List<Shot> = emptyList(),
    val clips:List<Clip> = emptyList(),val cuts:List<Cut> = emptyList(),
    val away:Boolean=false,val performance:Boolean=false,val sound:Boolean=true,
    val caption:Boolean=true,val revision:Long=0,val excluded:Set<String> = emptySet(),
    val grant:String="",val textConsent:Boolean=false,val planCalls:Int=0,val imageCalls:Int=0,val orderCalls:Int=0,val bytes:Long=0,
    val ducking:Boolean=false,val speechCalls:Int=0,val music:String?=null,val musicVolume:Float=.25f,val originalVolume:Float=1f,
    val inputRev:Long=0,val planRev:Long=0,val modeEpoch:Long=0,val consentRev:Long=0
){
    fun clip(id:String?)=clips.find{it.id==id}
    fun chosen(shot:String)=cuts.firstOrNull{shot in it.tasks && clip(it.source)?.available==true}
    fun done()=shots.count{chosen(it.id)!=null}
    fun next()=if(away)null else shots.firstOrNull{!it.skip && it.repeatable && chosen(it.id)==null}
    fun duration()=cuts.sumOf{it.length}
    fun missing()=(original+shots).distinctBy{it.id}.filter{chosen(it.id)==null}
    fun invalid()=cuts.any{cut->clip(cut.source)?.let{!it.available||cut.start<0||cut.end>it.duration||cut.length<=0}!=false}
    fun changeShot(shot:Shot)=copy(shots=shots.map{if(it.id==shot.id)shot.copy(manual=true) else it})
    fun replan(input:Idea, suggestions:List<Shot>):Project {
        val keep=shots.filter{it.lock||it.manual||it.skip||it.missing||chosen(it.id)!=null}
        val names=keep.map{it.name}.toMutableSet()
        val ids=keep.map{it.id}.toMutableSet()
        val fresh=suggestions.filter{names.add(it.name)}.map{item->
            val prior=shots.firstOrNull{it.name==item.name}?:original.firstOrNull{it.name==item.name}
            val id=prior?.id?:item.id
            item.copy(id=if(ids.add(id))id else uid())
        }
        val result=keep+fresh
        return copy(idea=input,title=if(title==idea.topic||title=="我的短片")input.topic else title,
            shots=result,original=original.ifEmpty{result})
    }
    // Only undo user edits. Permissions, metering, new imports and background checks are live data.
    fun undoEdit(previous:Project):Project {
        require(id==previous.id)
        return copy(cuts=previous.cuts,shots=previous.shots,original=previous.original,idea=previous.idea,
            title=previous.title,away=previous.away,excluded=previous.excluded,sound=previous.sound,
            caption=previous.caption,originalVolume=previous.originalVolume,musicVolume=previous.musicVolume,
            music=previous.music,ducking=previous.ducking,clips=clips.map{c->
                previous.clip(c.id)?.copy(quality=c.quality,available=c.available)?:c
            })
    }
    fun withoutShot(id:String)=copy(shots=shots.filterNot{it.id==id},cuts=cuts.map{it.copy(tasks=it.tasks-id)})
    fun withAlternative(shot:Shot):Project {
        val index=shots.indexOfFirst{it.id==shot.id}
        require(index>=0&&!shot.lock&&chosen(shot.id)==null)
        val other=Planner.alternative(shot)
        return copy(shots=shots.toMutableList().apply{
            set(index,shot.copy(skip=true,manual=true))
            add(index+1,other)
        })
    }
    fun splitShot(shot:Shot):Project{
        val idx=shots.indexOfFirst{it.id==shot.id}
        require(idx>=0&&!shot.lock)
        val detail=Shot(shot.name+" · 细节","靠近拍清细节，等动作结束","特写","补充局部信息",repeatable=shot.repeatable)
        val result=shots.toMutableList().apply{set(idx,shot.copy(manual=true));add(idx+1,detail.copy(manual=true))}
        return copy(shots=result)
    }
    fun mergeShot(shot:Shot):Project{
        val idx=shots.indexOfFirst{it.id==shot.id}
        require(idx>=0&&idx<shots.lastIndex&&!shot.lock)
        val next=shots[idx+1]
        require(!next.lock)
        val merged=shot.copy(name=(shot.name+"、"+next.name).take(60),cue=(shot.cue+"，"+next.cue).take(100),
            repeatable=shot.repeatable&&next.repeatable,skip=false,manual=true)
        return copy(shots=shots.toMutableList().apply{set(idx,merged);removeAt(idx+1)},
            cuts=cuts.map{if(next.id in it.tasks)it.copy(tasks=it.tasks+shot.id)else it})
    }
    fun removeClip(id:String):Project {
        require(cuts.none{it.source==id&&it.lock}){"请先在预览中解锁片段"}
        return copy(clips=clips.filterNot{it.id==id},cuts=cuts.filterNot{it.source==id})
    }
    fun acceptMatches(batch:List<Match>):Project{
        require(batch.isNotEmpty()&&batch.map{it.shot}.distinct().size==batch.size){"每个镜头只能选择一个候选"}
        return batch.fold(this){state,m->
            val clip=state.clip(m.clip)
            require(clip!=null&&clip.available&&clip.id !in state.excluded&&m.ms in 0 until clip.duration){"候选片段已失效"}
            require(state.shots.any{it.id==m.shot&&!it.skip}&&state.chosen(m.shot)==null){"镜头已改变，请重新核对"}
            state.select(Cut(clip.id,0,clip.duration,setOf(m.shot),evidence=m.ms))
        }
    }
    fun select(new:Cut, replace:String?=null):Project {
        val source=clip(new.source)
        require(source!=null && source.available && new.start>=0 && new.end<=source.duration && new.end>new.start){"请检查片段和取用范围"}
        val old=cuts.find{it.id==replace}
        require(replace==null || old!=null){"片段已改变，请重新选择"}
        require(old?.lock!=true){"请先解锁这段"}
        val assigned=new.tasks+(old?.tasks?:emptySet())
        var combined=new.copy(tasks=assigned,id=old?.id?:new.id)
        val result=mutableListOf<Cut>()
        var position:Int?=null
        for(curr in cuts){
            if(curr.id==replace){if(position==null)position=result.size;continue}
            val overlap=curr.source==new.source && curr.start<new.end && curr.end>new.start
            if(overlap){
                require(!curr.lock || (new.start>=curr.start && new.end<=curr.end)){"与已锁定区间重叠，请先解锁"}
                if(position==null)position=result.size
                if(curr.lock){
                    require(replace==null){"不能用已锁定区间替换其他片段"}
                    position=result.size
                }
                combined=combined.copy(id=if(curr.lock)curr.id else combined.id,
                    evidence=combined.evidence?:curr.evidence,start=minOf(curr.start,combined.start),end=maxOf(curr.end,combined.end),
                    tasks=curr.tasks+combined.tasks,lock=curr.lock||combined.lock)
            }else if(curr.tasks.any{it in assigned}){
                require(!curr.lock){"原片段已锁定"}
                val rest=curr.tasks-assigned
                if(rest.isNotEmpty())result+=curr.copy(tasks=rest) else if(position==null)position=result.size
            }else result+=curr
        }
        result.add(position?:result.size,combined)
        return copy(cuts=result,shots=shots.map{if(it.id in assigned)it.copy(skip=false,missing=false)else it},
            excluded=excluded-new.source)
    }
}
