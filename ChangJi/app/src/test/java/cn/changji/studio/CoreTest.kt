package cn.changji.studio

import org.junit.Assert.*
import org.junit.Test
import com.google.gson.Gson
import com.google.gson.JsonParser

class CoreTest {
    private val a=Clip("file:///private/a","展台",10000,id="a")
    private val b=Clip("file:///private/b","观众",8000,id="b")
    private val shots=listOf(Shot("全貌","拍完整",id="1"),Shot("细节","稳定",id="2"))
    private val p=Project(clips=listOf(a,b),shots=shots,original=shots)
    @Test fun unorderedIntent(){
        val intent=Planner.parse("想突出作品。剪成一分三十秒。我在拍摄影社招新。")
        assertEquals("摄影社招新",intent.topic)
        assertEquals("作品",intent.focus)
        assertEquals(90000L,intent.goal.ms)
        assertEquals(125000L,Planner.time("两分钟5秒").ms)
        assertEquals(30000L,Planner.time("把素材剪成30秒").ms)
        assertEquals(Goal(),Planner.time("素材有 2 分钟 30 秒"))
    }
    @Test fun replanKeepsDecisions(){
        val revised=p.changeShot(shots.first().copy(cue="等到讲解结束")).replan(Idea(),shots.map{it.copy(id=uid())})
        assertEquals("等到讲解结束",revised.shots.first().cue)
        assertEquals("2",revised.shots.last().id)
        assertEquals(2,revised.shots.size)
        val complete=revised.select(Cut("a",0,3000,setOf("1","2")))
        assertTrue(complete.missing().isEmpty())
    }
    @Test fun substituteIsNotProof(){
        val alt=p.withAlternative(shots.first())
        assertTrue(alt.shots.first().skip)
        val filmed=alt.select(Cut("a",0,3000,setOf(alt.shots[1].id)))
        assertNull(filmed.chosen("1"))
        assertEquals(1,filmed.done())
        assertEquals("2",filmed.next()!!.id)
        assertTrue(filmed.missing().any{it.id=="1"})
    }
    @Test fun renamedShotNeverDuplicatesId(){
        val next=p.changeShot(shots.first().copy(name="改过的全貌")).replan(Idea(),shots)
        assertEquals(next.shots.size,next.shots.distinctBy{it.id}.size)
        assertEquals("改过的全貌",next.shots.first().name)
    }
    @Test fun batchRequiresAvailableCandidates(){
        val first=Match("1","a",3000,"展台")
        val second=Match("2","a",3400,"作品")
        val batch=listOf(first,second)
        val chosen=p.acceptMatches(batch)
        assertEquals(2,chosen.done())
        assertEquals(10000L,chosen.duration())
        assertThrows(IllegalArgumentException::class.java){p.acceptMatches(batch+first)}
        assertThrows(IllegalArgumentException::class.java){p.copy(excluded=setOf("a")).acceptMatches(batch)}
        assertThrows(IllegalArgumentException::class.java){chosen.acceptMatches(batch)}
        assertEquals(p.cuts,chosen.undoEdit(p).cuts)
    }
    @Test fun undoKeepsState(){
        val saved=p.copy(textConsent=true,music="old",ducking=true)
        val c=Clip("file:///private/new","后来导入",1500)
        val revised=saved.copy(textConsent=false,planCalls=3,bytes=3000,music="new",ducking=false,
            originalVolume=.2f,clips=listOf(a.copy(quality="过暗",captions=listOf(Caption(0,300,"新增"))),b,c))
        val restored=revised.undoEdit(saved)
        assertFalse(restored.textConsent)
        assertEquals(3,restored.planCalls)
        assertEquals("old",restored.music)
        assertEquals(1f,restored.originalVolume,0f)
        assertTrue(restored.ducking)
        assertEquals(c,restored.clips.last())
        assertTrue(restored.clip("a")!!.captions.isEmpty())
        assertEquals("过暗",restored.clip("a")!!.quality)
    }
    @Test fun lockIdentity(){
        val locked=Cut("a",0,5000,lock=true,evidence=2000L)
        val another=Cut("b",0,3000)
        val state=p.copy(cuts=listOf(locked,another))
        val sub=Cut("a",1000,2000)
        assertEquals(state.cuts,state.select(sub).cuts)
        assertThrows(IllegalArgumentException::class.java){state.select(sub,another.id)}
    }
    @Test fun chinese(){
        val idea=Planner.parse("我在拍摄影社招新。剪半分钟。想突出作品。")
        assertEquals("摄影社招新",idea.topic)
        assertEquals("作品",idea.focus)
        assertEquals(30000L,idea.goal.ms)
        assertEquals(Goal(Limit.EXACT,30000),Planner.time("正好三十秒"))
        assertEquals(Goal(Limit.MAX,120000),Planner.time("不超过两分钟"))
        assertEquals(60000L,Planner.time("做 30 秒，改成 60 秒").ms)
    }
    @Test fun durationNotRequested(){
        listOf("拍了半分钟素材","素材有30秒","活动持续10分钟","只想拍作品").forEach{
            assertEquals(it,Goal(),Planner.time(it))
        }
    }
    @Test fun cases(){
        val starts=listOf("摄影社招新","篮球比赛","朋友聚餐","毕业典礼").map{
            val idea=Planner.parse(it)
            val names=Planner.suggest(idea).map{it.name}
            assertEquals(names,Planner.suggest(idea.copy(goal=Goal(Limit.MAX,30000))).map{it.name})
            names.first()
        }
        assertEquals(4,starts.distinct().size)
    }
    @Test fun eighteen(){
        val full=p.select(Cut("a",0,10000)).select(Cut("b",0,8000))
        assertEquals(18000L,full.duration())
        assertNull(Goal().conflict(full.duration()))
        assertNull(Goal(Limit.MAX,30000).conflict(full.duration()))
        assertNull(Goal(Limit.APPROX,30000).conflict(full.duration()))
        assertEquals("还差 00:12.0",Goal(Limit.EXACT,30000).conflict(full.duration()))
        assertNotNull(Goal(Limit.MAX,30000).conflict(35000))
    }
    @Test fun overlap(){
        val x=p.select(Cut("a",0,7000,setOf("1"))).select(Cut("a",3000,10000,setOf("2")))
        assertEquals(10000L,x.duration());assertEquals(2,x.done())
        assertEquals(1,x.cuts.size)
        assertEquals(1,x.select(Cut("b",0,6000,setOf("1"))).chosen("2")!!.tasks.size)
    }
    @Test fun disconnected(){
        val x=p.select(Cut("a",0,3000)).select(Cut("a",7000,10000))
        assertEquals(6000L,x.duration());assertEquals(2,x.cuts.size)
        assertEquals(9000L,x.select(Cut("b",0,3000)).duration())
        assertEquals(10000L,x.select(Cut("a",2000,8000)).duration())
    }
    @Test fun cutSuggestionsDoNotSplitSteadyShot(){
        fun level(ms:Long,value:Int)=ms to IntArray(256){value}
        val steady=listOf(level(0,100),level(1500,102),level(3000,94))
        assertTrue(visualBoundaries(steady).isEmpty())
        val change=steady+listOf(level(4000,190),level(4800,89),level(6000,87))
        assertEquals(listOf(4800L),visualBoundaries(change))
    }
    @Test fun invalidSelection(){
        listOf(Cut("a",0,0),Cut("a",1,12000),Cut("a",-1,10),Cut("z",0,900)).forEach{
            assertThrows(IllegalArgumentException::class.java){p.select(it)}
        }
    }
    @Test fun locks(){
        val item=Cut("a",0,6000,setOf("1"),lock=true)
        val x=p.select(item)
        assertThrows(IllegalArgumentException::class.java){x.removeClip("a")}
        assertThrows(IllegalArgumentException::class.java){x.select(Cut("a",100,7000))}
        assertThrows(IllegalArgumentException::class.java){x.select(Cut("b",0,5000,setOf("1")))}
        assertThrows(IllegalArgumentException::class.java){x.select(Cut("b",0,5000),item.id)}
    }
    @Test fun skipsAndRecovery(){
        val x=p.changeShot(shots[0].copy(skip=true)).withoutShot("2")
        assertNull(x.next());assertEquals(2,x.missing().size)
        assertNull(p.copy(away=true).next())
        val restored=p.select(Cut("a",0,1000,setOf("1"))).copy(performance=true)
        assertEquals(restored,Gson().fromJson(Gson().toJson(restored),Project::class.java))
    }
    @Test fun privacy(){
        val sample=Sample("a",100,"abc","f")
        val quick=p.copy(textConsent=true)
        assertThrows(IllegalArgumentException::class.java){payload(p,emptyList())}
        assertThrows(IllegalArgumentException::class.java){payload(quick,listOf(sample))}
        val perf=quick.copy(performance=true)
        assertThrows(IllegalArgumentException::class.java){payload(perf,List(4){sample})}
        assertFalse(payload(perf,listOf(sample)).contains("private"))
        assertFalse(payload(quick,emptyList()).contains("jpeg"))
    }
    @Test fun evidence(){
        val input=listOf(Sample("a",3000,"x","f"))
        val data="""{"candidates":[{"taskId":"1","assetId":"a","frameIds":["f"],"reason":"可见展台"}]}"""
        fun matches(s:String)=validateMatches(p,input,JsonParser.parseString(s).asJsonObject)
        assertEquals(3000L,matches(data).single().ms)
        assertTrue(matches(data.replace("可见展台","推断比分")).isEmpty())
        assertTrue(matches(data.replace("\"f\"","\"unknown\"")).isEmpty())
        assertTrue(matches(data.replace("\"a\"","\"b\"")).isEmpty())
    }
    @Test fun requestVersionsAndWindows(){
        val long=p.copy(clips=listOf(a.copy(duration=50000,assetRev=3)),textConsent=true,performance=true,modeEpoch=2)
        val frame=Sample("a",37000,"img",windowStartMs=30000,assetRev=3)
        val body=JsonParser.parseString(payload(long,listOf(frame))).asJsonObject
        checkReply(body,body.deepCopy())
        for(field in listOf("requestId","revision","projectId","modeEpoch","inputRev","planRev","consentRev")){
            assertThrows(IllegalArgumentException::class.java){checkReply(body,body.deepCopy().apply{remove(field)})}
        }
        assertThrows(IllegalArgumentException::class.java){payload(long,listOf(frame.copy(assetRev=2)))}
        assertThrows(IllegalArgumentException::class.java){payload(long,listOf(frame.copy(ptsMs=45000)))}
        assertThrows(IllegalArgumentException::class.java){payload(long,listOf(frame,frame.copy(frameId="other",windowStartMs=35000)))}
    }
    @Test fun splitMerge(){
        val x=p.splitShot(shots.first())
        assertEquals(3,x.shots.size)
        assertEquals(2,x.mergeShot(shots.first()).shots.size)
        assertThrows(IllegalArgumentException::class.java){p.mergeShot(shots.last())}
    }
    @Test fun orderConstraints(){
        val state=p.copy(cuts=listOf(Cut("a",0,800,id="i1",lock=true),Cut("b",0,800,id="i2")))
        fun validate(s:String)=validateOrder(state,JsonParser.parseString(s).asJsonObject)
        assertEquals(state.cuts,validate("""{"order":["i1","i2"]}"""))
        assertThrows(IllegalArgumentException::class.java){validate("""{"order":["i2","i1"]}""")}
        assertThrows(IllegalArgumentException::class.java){validate("""{"order":["i1","i1"]}""")}
    }
    @Test fun localVoiceAndSubtitle(){
        val source=a.copy(captions=listOf(Caption(2500,4200,"你好"),Caption(9200,9500,"后一句")),
            speech=listOf(SpeechRange(3300,4300)))
        val part=Cut("a",3000,8000)
        val intro=Cut("b",0,5000)
        assertEquals(listOf(Caption(0,1200,"你好")),cutCaptions(source,part))
        val draft=p.copy(clips=listOf(source,b),cuts=listOf(intro,part))
        assertEquals(listOf(SpeechRange(5300,6300)),draft.voiceTimeline())
        val moved=draft.copy(cuts=listOf(part,intro)).voiceTimeline()
        assertEquals(1f,duckGain(0,moved),.001f)
        assertEquals(.355f,duckGain(301,moved),.001f)
        assertEquals(1f,duckGain(1651,moved),.001f)
        assertTrue(draft.copy(sound=false).voiceTimeline().isEmpty())
    }
    @Test fun sourceTime(){
        val cut=Cut("a",3000,8000)
        val json="""{"segments":[{"startMs":350,"endMs":2000,"text":"招新"}]}"""
        assertEquals(Caption(3350,5000,"招新"),timedCaptions(JsonParser.parseString(json).asJsonObject,cut).single())
        assertThrows(IllegalArgumentException::class.java){timedCaptions(JsonParser.parseString(json.replace("2000","7000")).asJsonObject,cut)}
    }
    @Test fun silenceIsNotVoice(){
        val probe=SpeechProbe()
        for(i in 0 until 16000)probe.accept(0,i/16L)
        assertTrue(probe.ranges.isEmpty())
        for(i in 0 until 16000)probe.accept((2000*kotlin.math.sin(i*2*kotlin.math.PI*180/16000)).toInt(),i/16L)
        assertEquals(1,probe.ranges.size)
    }
}
