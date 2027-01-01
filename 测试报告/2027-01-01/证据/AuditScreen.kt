package cn.changji.studio
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="w320dp-h640dp")
@LooperMode(LooperMode.Mode.PAUSED)
class AuditScreen {
 @get:Rule val screen=createAndroidComposeRule<MainActivity>()
 private fun begin():Studio{
    val vm=screen.activity.studio
    screen.waitUntil(12000){org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle();vm.ready}
    screen.runOnIdle{vm.agreed=true;vm.activate(Project())}
    screen.waitForIdle()
    return vm
 }
 @Test fun u01_override(){
    val vm=begin()
    screen.onNodeWithText("场记").performClick()
    screen.onNodeWithText("场合").performScrollTo().performTextReplacement("我手改的场合")
    screen.onNodeWithText("先去拍").performScrollTo().performClick()
    screen.onNodeWithText("场记").performClick()
    screen.onNodeWithText("我手改的场合").assertExists()
    screen.onNodeWithText("一句或几句话").performScrollTo().performTextReplacement("拍毕业")
    screen.runOnIdle{Assert.assertEquals("毕业", vm.pending?.topic)}
 }
 @Test fun u02_renameLost(){
    val vm=begin()
    val item=Clip("file:///test.mp4","原始标题",900,quality="正常")
    screen.runOnIdle{vm.activate(Project(clips=listOf(item)));vm.tab(Page.LIBRARY);vm.edit(item)}
    screen.onNodeWithText("标题").performScrollTo().performTextReplacement("还在输入的标题")
    screen.onNodeWithContentDescription("返回").performClick()
    screen.runOnIdle{Assert.assertEquals("原始标题",vm.project.clips.single().name);Assert.assertEquals(Page.LIBRARY,vm.page)}
 }
 @Test fun u03_back(){
    val vm=begin()
    screen.runOnIdle{vm.plan(Idea());vm.tab(Page.LIBRARY);vm.tab(Page.PREVIEW);vm.back();Assert.assertEquals(Page.LIST,vm.page)}
 }
 @Test fun u04_closing(){
    val vm=begin()
    screen.runOnIdle{vm.plan(Idea());vm.change(vm.project.copy(away=true))}
    screen.onNodeWithText("回到现场").assertExists()
    screen.onNodeWithText("去拍").assertDoesNotExist()
 }
 @Config(qualifiers="w640dp-h320dp-land")
 @Test fun u05_landscape(){
    begin()
    listOf("允许使用相机","从相册导入","相册","拍摄").forEach{
       val n=screen.onNodeWithText(it)
       println(it+" "+n.fetchSemanticsNode().boundsInRoot+" displayed="+n.isDisplayed())
    }
    println("shutter "+screen.onNodeWithContentDescription("开始录制").fetchSemanticsNode().boundsInRoot)
    println("root "+screen.onRoot().fetchSemanticsNode().boundsInRoot)
 }
}
