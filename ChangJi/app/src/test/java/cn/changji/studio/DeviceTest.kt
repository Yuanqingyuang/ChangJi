package cn.changji.studio

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="w390dp-h844dp")
@LooperMode(LooperMode.Mode.PAUSED)
class DeviceTest {
    @get:Rule val screen=createAndroidComposeRule<MainActivity>()
    @Test fun migrateFirstDraftSchema(){
        val context=screen.activity.application
        val name="migration-"+uid()+".db"
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO){
            context.openOrCreateDatabase(name,0,null).use{old->
                old.execSQL("CREATE TABLE Draft (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, updated INTEGER NOT NULL, json TEXT NOT NULL)")
                old.execSQL("INSERT INTO Draft VALUES ('d','原始草稿',1,'{}')")
                old.version=1
            }
            val db=androidx.room.Room.databaseBuilder(context,StudioDb::class.java,name).addMigrations(migration1To2).build()
            try{
                Assert.assertEquals("原始草稿",db.drafts().list().single().title)
                Assert.assertTrue(db.drafts().pending().isEmpty())
            }finally{db.close();context.deleteDatabase(name)}
        }
    }
    @Test fun firstLaunch(){
        val vm=screen.activity.studio
        screen.waitUntil(12000){org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();vm.ready}
        screen.onNodeWithText("欢迎使用场记").assertExists()
        screen.onNodeWithText("同意并继续").performClick()
        screen.onNodeWithText("允许使用相机").assertExists()
        screen.onNodeWithText("相册").assertExists()
        screen.onNodeWithText("场记").performClick()
        screen.onNodeWithText("一句或几句话").performTextInput("我在拍摄影社招新。剪半分钟。想突出作品。")
        screen.onNodeWithText("生成清单").performScrollTo().performClick()
        screen.onNodeWithText("摄影社招新").assertExists()
        screen.runOnIdle{
            vm.target=vm.project.shots.first().id
            vm.proof=200L
            vm.returning=Page.LIST
            vm.page=Page.PLAYER
            vm.back()
            Assert.assertNull(vm.target)
            Assert.assertNull(vm.proof)
        }
        screen.onNodeWithText("素材库").assertExists()
        screen.onNodeWithText("已撤场").performClick()
        screen.onNodeWithText("回到现场").assertExists()
        screen.onNodeWithText("去拍").assertDoesNotExist()
        screen.onNodeWithText("素材库").performClick()
        screen.onNodeWithText("还没有素材").assertExists()
        screen.onNodeWithText("我的").performClick()
        screen.onNodeWithText("管理草稿").performClick()
        screen.waitUntil(8000){org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();vm.drafts.isNotEmpty()}
        val row=vm.drafts.first()
        val stored=kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO){vm.store.load(row)}
        Assert.assertTrue(stored.away)
        screen.onNodeWithText("新建空白草稿").performClick()
        Assert.assertTrue(vm.project.shots.isEmpty())
    }
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun compositionConfiguration(){
        val a=Clip("file:///a.mp4","作品",8000,false,id="a",filter=1,sticker="现场")
        val b=Clip("file:///b.mp4","人物",11000,true,id="b",filter=2)
        val p=Project(title="摄影社",clips=listOf(a,b),cuts=listOf(Cut("a",1000,6000),Cut("b",0,11000)))
        val media=composition(p,1080)
        val video=media.sequences.single()
        Assert.assertEquals(setOf(1,2),video.trackTypes.toSet())
        Assert.assertEquals(2,video.editedMediaItems.size)
        Assert.assertEquals(1000L,video.editedMediaItems[0].mediaItem.clippingConfiguration.startPositionMs)
        Assert.assertEquals(6000L,video.editedMediaItems[0].mediaItem.clippingConfiguration.endPositionMs)
        val withMusic=composition(p.copy(sound=false,music="file:///music.mp3"),720)
        Assert.assertEquals(setOf(2),withMusic.sequences[0].trackTypes.toSet())
        Assert.assertTrue(withMusic.sequences[1].isLooping)
    }
    @Test fun deletionAndRecovery(){
        val vm=screen.activity.studio
        val id=uid()
        val privateFile=java.io.File(vm.store.dir(id),"owned.mp4").apply{writeText("test")}
        val original=java.io.File(vm.app.cacheDir,"outside.mp4").apply{writeText("external")}
        val a=Clip(android.net.Uri.fromFile(privateFile).toString(),"原片",5000,id="a",owned=true)
        val b=Clip(android.net.Uri.fromFile(original).toString(),"相册",6000,id="b")
        val item=Project(id=id,clips=listOf(a,b),cuts=listOf(Cut("a",500,1500,lock=true)),performance=true,away=true)
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO){
            val db=vm.store
            db.save(item)
            val row=db.dao.list().single{it.id==id}
            val copy=db.load(row)
            Assert.assertTrue(copy.performance&&copy.away)
            Assert.assertTrue(copy.cuts.single().lock)
            Assert.assertEquals(1000L,copy.duration())
            db.saveRemoval(item.removeClip("b"),b)
            db.saveRemoval(item.removeClip("b"),b.copy(owned=true))
            Assert.assertTrue(db.dao.pending().isEmpty())
            Assert.assertTrue(original.isFile)
            db.saveRemoval(item.copy(clips=listOf(b),cuts=emptyList()),a)
            Assert.assertTrue(privateFile.exists())
            Assert.assertEquals("owned.mp4",db.dao.pending().single().filename)
            Assert.assertTrue(db.retryDeletes())
            Assert.assertFalse(privateFile.exists())
            Assert.assertFalse(db.load(row).clips.first{it.id=="a"}.available)
            db.deleteDrafts(listOf(id))
            Assert.assertTrue(db.dao.list().none{it.id==id})
            Assert.assertTrue(db.retryDeletes())
            Assert.assertTrue(db.retryDeletes())
            Assert.assertFalse(privateFile.parentFile!!.exists())
            Assert.assertTrue(original.isFile)
        }
    }
}
