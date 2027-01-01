package cn.changji.studio

import android.media.MediaMetadataRetriever
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.os.SystemClock
import android.view.SurfaceView
import android.view.ViewGroup
import android.util.Log
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.runner.RunWith

/** Explicit opt-in. Uses real camera, leaves a new draft and a public test export. */
@RunWith(AndroidJUnit4::class)
class CameraExportTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun report(msg:String){ Log.i("CjDeviceRun",msg) }
    private fun clickNode(node:SemanticsNodeInteraction){
        node.performSemanticsAction(SemanticsActions.OnClick){check(it())}
        ui.waitForIdle()
    }
    private fun tap(label:String){
        report("ACTION "+label)
        clickNode(ui.onNodeWithText(label))
    }
    private fun camera(label:String)=clickNode(ui.onNodeWithContentDescription(label))
    @Test fun recordTrimExport(){
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("recordCamera")=="yes")
        val activity=ui.activity
        val mixed=InstrumentationRegistry.getArguments().getString("mixedAudio")=="yes"
        if(mixed)check(activity.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==android.content.pm.PackageManager.PERMISSION_GRANTED){"需要先在应用内允许收音"}
        val vm=activity.studio
        ui.waitUntil(12000){vm.ready}
        check(vm.agreed)
        ui.runOnIdle{activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)}
        tap("我的")
        tap("管理草稿")
        tap("新建空白草稿")
        check(vm.project.clips.isEmpty())
        Thread.sleep(2000)
        for(i in 1..2){
            report("START "+i)
            val startBounds=ui.onNodeWithContentDescription("开始录制").fetchSemanticsNode().boundsInRoot
            camera("开始录制")
            ui.waitUntil(3500){vm.recording}
            Thread.sleep(3700)
            val stopBounds=ui.onNodeWithContentDescription("停止录制").fetchSemanticsNode().boundsInRoot
            camera("停止录制")
            report("SHUTTER start="+startBounds.center+" stop="+stopBounds.center)
            check(startBounds.center==stopBounds.center)
            ui.waitUntil(10000){!vm.finalizing&&!vm.recording&&vm.project.clips.size==i}
            val clip=vm.project.clips.first()
            check(clip.duration>=2000)
            report("REC "+i+" ms="+clip.duration+" audio="+clip.audio)
            if(mixed)check(clip.audio==(i==1))
            if(i==1){
                if(mixed)camera("收音")
                tap("2×")
                Thread.sleep(450)
            }
        }
        tap("素材库")
        tap("多选")
        tap("现场片段 1")
        tap("现场片段 2")
        tap("加入成片 · 2")
        ui.waitUntil(6000){vm.page==Page.PREVIEW}
        val initial=vm.project.duration()
        check(vm.project.cuts.size==2)
        val handles=ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress),useUnmergedTree=true)
        handles[0].performSemanticsAction(SemanticsActions.SetProgress){check(it(650f))}
        tap("应用裁剪")
        check(vm.project.duration()<initial)
        val originalOrder=vm.project.cuts
        clickNode(ui.onNodeWithContentDescription("后移"))
        check(vm.project.cuts==originalOrder.reversed())
        val title=if(mixed)"场记混剪测试" else "场记真机测试"
        ui.onNode(hasSetTextAction()).performTextReplacement(title)
        tap("保存标题")
        check(vm.project.title==title)
        report("EDIT original="+initial+" after="+vm.project.duration()+" reversed=true title=true")
        Thread.sleep(1000)
        check(ui.onAllNodesWithText("当前素材无法预览，请换片或检查授权").fetchSemanticsNodes().isEmpty())
        tap("导出")
        ui.waitUntil(6000){vm.page==Page.EXPORT}
        val started=SystemClock.elapsedRealtime()
        tap("确认保存到相册")
        ui.waitUntil(95000){vm.exported!=null||vm.message!=null}
        val dest=checkNotNull(vm.exported){vm.message.orEmpty()}
        report("EXPORT elapsed="+(SystemClock.elapsedRealtime()-started)+" uri="+dest)
        ui.onNodeWithText("已保存到系统相册").assertExists()
        activity.contentResolver.query(dest,arrayOf("_display_name","relative_path","is_pending","_size"),null,null,null)!!.use{
            check(it.moveToFirst()&&it.getInt(2)==0&&it.getLong(3)>0)
            report("OUTPUT "+it.getString(1)+it.getString(0)+" bytes="+it.getLong(3))
        }
        val ex=MediaExtractor()
        try{
            ex.setDataSource(activity,dest,null)
            val tracks=(0 until ex.trackCount).map{ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)}
            report("MIME "+tracks)
            check("video/avc" in tracks)
            if(vm.project.clips.any{it.audio})check("audio/mp4a-latm" in tracks)
            if(mixed){
                val audio=tracks.indexOf("audio/mp4a-latm")
                ex.selectTrack(audio)
                val boundary=vm.project.cuts.first().length*1000
                var early=0
                var late=0
                var last=-1L
                // AAC encoder delay can give the first packets negative timestamps.
                // The selected track index, not the timestamp, signals end of stream.
                while(ex.sampleTrackIndex==audio){
                    last=ex.sampleTime
                    if(early+late==0)report("AAC firstUs="+last)
                    check(ex.sampleSize>0)
                    if(last<boundary)early++ else late++
                    if(!ex.advance())break
                }
                report("AAC packets beforeCut="+early+" afterCut="+late+" lastUs="+last)
                check(early>10&&late>10&&last>vm.project.duration()*1000-250000)
            }
        }finally{ex.release()}
        MediaMetadataRetriever().use{r->
            r.setDataSource(activity,dest)
            val ms=r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
            val a=r.getFrameAtTime(400000,MediaMetadataRetriever.OPTION_CLOSEST)!!
            val b=r.getFrameAtTime((ms-400)*1000,MediaMetadataRetriever.OPTION_CLOSEST)!!
            report("DECODE ms="+ms+" width="+a.width+" height="+a.height+" endWidth="+b.width)
            check(a.width==1080&&a.height==1920&&kotlin.math.abs(ms-vm.project.duration())<400)
            a.recycle();b.recycle()
        }
        val surface=ui.runOnIdle{
            SurfaceView(activity).also{activity.addContentView(it,ViewGroup.LayoutParams(360,640))}
        }
        ui.waitUntil(5000){surface.holder.surface.isValid}
        val player=MediaPlayer()
        try{
            player.setDisplay(surface.holder)
            player.setDataSource(activity,dest)
            player.setVolume(0f,0f)
            player.prepare()
            player.start()
            ui.waitUntil(5000){player.currentPosition>500}
            report("PLAYBACK position="+player.currentPosition)
            check(player.currentPosition>300)
        }finally{
            player.release()
            ui.runOnIdle{(surface.parent as? ViewGroup)?.removeView(surface)}
        }
        val row=vm.store.dao.list().first{it.id==vm.project.id}
        val saved=vm.store.load(row)
        check(saved.cuts==vm.project.cuts&&saved.title==title)
        report("PASS restored=true")
    }
}
