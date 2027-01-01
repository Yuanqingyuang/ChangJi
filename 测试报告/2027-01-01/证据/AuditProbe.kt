package cn.changji.studio

import org.junit.*
import org.junit.Assert.*
import com.google.gson.JsonParser

/** Characterization only. A pass here reproduces the observed behavior, not a release gate. */
class AuditProbe {
    private val c=Clip("file:///placeholder.mp4","A",10000,id="a")
    private val a=Shot("镜头甲","甲",id="A")
    private val b=Shot("镜头乙","乙",id="B")
    private val p=Project(shots=listOf(a,b),original=listOf(a,b),clips=listOf(c))
    @Test fun q01_clock(){assertEquals("超过上限 00:00.0",Goal(Limit.MAX,5000).conflict(5033))}
    @Test fun q02_half(){assertEquals(60000L,Planner.time("剪一分半").ms)}
    @Test fun q03_decimal(){assertEquals(300000L,Planner.time("剪1.5分钟").ms)}
    @Test fun q04_merge(){
        val m=p.select(Cut(c.id,0,1000,setOf(a.id))).select(Cut(c.id,2000,3000,setOf(b.id))).mergeShot(a)
        assertEquals(2,m.cuts.count{a.id in it.tasks})
        assertTrue(m.cuts.any{b.id in it.tasks} && m.shots.none{it.id==b.id})
    }
    @Test fun q05_split(){
        val split=p.splitShot(a.copy(name="重命名"))
        assertEquals("重命名",split.shots.first().name)
        assertEquals("重命名 · 细节",split.shots[1].name)
    }
    @Test fun q06_replan(){
        val same=p.changeShot(a.copy(name="新名称")).replan(Idea(), listOf(a,b))
        assertTrue(same.shots.map{it.name}.containsAll(listOf("新名称","镜头甲")))
    }
    @Test fun q07_oldName(){assertEquals("镜头甲",p.changeShot(a.copy(name="新名称")).missing().first().name)}
    @Test fun q08_reselect(){
        val x=p.select(Cut(c.id,2000,3000,setOf(a.id)))
        assertEquals(10000L,x.select(Cut(c.id,0,10000)).duration())
    }
    @Test fun q09_evidence(){
        val x=p.acceptMatches(listOf(Match(a.id,c.id,100,"A"),Match(b.id,c.id,9000,"B")))
        assertEquals(1,x.cuts.size)
        assertEquals(9000L,x.chosen(a.id)!!.evidence)
    }
    @Test fun q10_emptyTasks(){
        val x=p.copy(textConsent=true,performance=true,shots=listOf(a.copy(skip=true)))
        val body=payload(x,listOf(Sample(c.id,0,"x")))
        assertEquals(0,JsonParser.parseString(body).asJsonObject.getAsJsonArray("tasks").size())
    }
    @Test fun q11_subsecond(){assertEquals("00:00",clock(740).substringBefore('.'))}
    @Test fun q12_judgement(){
        val reply=JsonParser.parseString("""{"candidates":[{"taskId":"A","assetId":"a","frameIds":["f"],"reason":"红队以三比二夺冠"}]}""").asJsonObject
        assertEquals(1,validateMatches(p,listOf(Sample("a",500,"x","f")),reply).size)
    }
    @Test fun q13_missingShot(){
        val z=p.withoutShot(a.id)
        assertTrue(z.missing().any{it.id==a.id})
    }
    @Test fun q14_replanMerged(){
        val z=p.mergeShot(a).replan(Idea(),listOf(a,b))
        assertEquals(3,z.shots.size)
    }
}
