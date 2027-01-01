package cn.changji.studio
import androidx.core.net.toUri
import androidx.core.content.edit

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.graphics.get
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.gson.Gson
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.ensureActive

@Entity
data class Draft(@PrimaryKey val id:String, val title:String, val updated:Long, val json:String)
@Entity(primaryKeys=["project","filename"])
data class Cleanup(val project:String,val filename:String)
@Dao
interface DraftDao {
    @Query("SELECT * FROM Draft ORDER BY updated DESC") fun list():List<Draft>
    @Insert(onConflict=OnConflictStrategy.REPLACE) fun write(draft:Draft)
    @Query("DELETE FROM Draft WHERE id=:id") fun delete(id:String)
    @Query("DELETE FROM Draft") fun clear()
    @Insert(onConflict=OnConflictStrategy.IGNORE) fun enqueue(job:Cleanup)
    @Query("SELECT * FROM Cleanup") fun pending():List<Cleanup>
    @Delete fun complete(job:Cleanup)
}
val migration1To2=object:Migration(1,2){
    override fun migrate(db:SupportSQLiteDatabase){
        db.execSQL("CREATE TABLE IF NOT EXISTS Cleanup (project TEXT NOT NULL, filename TEXT NOT NULL, PRIMARY KEY(project, filename))")
    }
}
@Database(entities=[Draft::class,Cleanup::class],version=2)
abstract class StudioDb: RoomDatabase(){ abstract fun drafts():DraftDao }

class Store(val app:Context){
    private val database=Room.databaseBuilder(app,StudioDb::class.java,"studio.db").addMigrations(migration1To2).build()
    val dao=database.drafts()
    fun close()=database.close()
    val prefs=app.getSharedPreferences("local",Context.MODE_PRIVATE)
    private val gson=Gson()
    fun save(p:Project)=dao.write(Draft(p.id,p.title,System.currentTimeMillis(),gson.toJson(p)))
    fun dir(id:String):File{
        require(id.matches(Regex("[a-f0-9-]{36}")))
        return File(app.filesDir,id).also{it.mkdirs()}
    }
    fun load(row:Draft):Project{
        val p=gson.fromJson(row.json,Project::class.java)
        val clips=p.clips.map{c->
            val uri=c.uri.toUri()
            val ok=runCatching{
                if(uri.scheme=="file")uri.path?.let{File(it).run{isFile && canRead()}}==true
                else app.contentResolver.openAssetFileDescriptor(uri,"r")?.use{true}==true
            }.getOrDefault(false)
            c.copy(available=ok)
        }
        val removed=dao.pending().filter{it.project==p.id}.map{it.filename}.toSet()
        val files=dir(p.id).listFiles().orEmpty().filter{it.extension=="mp4"&&it.name !in removed&&clips.none{c->c.uri==Uri.fromFile(it).toString()}}
        val recovered=files.mapNotNull{file->
            runCatching{inspect(app,Uri.fromFile(file),"恢复的片段",true).copy(note="上次中断，请回看确认")}.getOrNull()
        }
        return p.copy(clips=recovered+clips)
    }
    // Commit the edit and deletion intent together. Never queue an external URI.
    fun saveRemoval(p:Project,c:Clip){
        require(p.clip(c.id)==null)
        database.runInTransaction{
            save(p)
            val uri=c.uri.toUri()
            if(c.owned&&uri.scheme=="file"&&p.clips.none{it.uri==c.uri}){
                val file=File(requireNotNull(uri.path)).canonicalFile
                if(file.parentFile==dir(p.id).canonicalFile&&file.extension=="mp4")
                    dao.enqueue(Cleanup(p.id,file.name))
            }
        }
    }
    fun deleteDrafts(ids:List<String>){
        database.runInTransaction{
            ids.forEach{id->dao.enqueue(Cleanup(id,""));dao.delete(id)}
        }
    }
    fun retryDeletes():Boolean{
        for(job in dao.pending()){
            val ok=runCatching{
                require(job.project.matches(Regex("[a-f0-9-]{36}")))
                val root=File(app.filesDir,job.project).canonicalFile
                require(root.parentFile==app.filesDir.canonicalFile)
                if(job.filename.isEmpty())!root.exists()||root.deleteRecursively()
                else{
                    val file=File(root,job.filename).canonicalFile
                    require(file.parentFile==root&&file.extension=="mp4")
                    !file.exists()||file.delete()
                }
            }.getOrDefault(false)
            if(ok)dao.complete(job)
        }
        return dao.pending().isEmpty()
    }
    fun releaseUnused(){
        val all=dao.list()
        app.contentResolver.persistedUriPermissions.forEach{perm->
            if(all.none{row->row.json.contains(gson.toJson(perm.uri.toString()))})
                runCatching{app.contentResolver.releasePersistableUriPermission(perm.uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}
        }
    }
}
fun inspect(ctx:Context,uri:Uri,title:String,owned:Boolean):Clip=MediaMetadataRetriever().use{r->
    r.setDataSource(ctx,uri)
    val duration=r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?:0
    require(duration>0 && r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)=="yes"){"无法读取视频，请重新选择"}
    Clip(uri.toString(),title,duration,r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)=="yes",owned=owned)
}

fun frame(ctx:Context,c:Clip,time:Long=0,size:Int=240):Bitmap?=runCatching{
    MediaMetadataRetriever().use{r->
        r.setDataSource(ctx,c.uri.toUri())
        r.getScaledFrameAtTime(time*1000,MediaMetadataRetriever.OPTION_CLOSEST,size,size)
    }
}.getOrNull()

// Suggest visible changes only. A transition does not imply that a sentence has ended.
fun visualBoundaries(samples:List<Pair<Long,IntArray>>):List<Long>{
    val changes=samples.zipWithNext().mapNotNull{(a,b)->
        if(a.second.isEmpty()||a.second.size!=b.second.size)return@mapNotNull null
        val diff=a.second.indices.sumOf{abs(a.second[it]-b.second[it])}/a.second.size
        if(diff<40)null else b.first to diff
    }
    val result=mutableListOf<Long>()
    for((ms,_) in changes.sortedByDescending{it.second}){
        if(result.none{abs(it-ms)<1000})result.add(ms)
        if(result.size==4)break
    }
    return result.sorted()
}
suspend fun suggestPoints(ctx:Context,c:Clip):List<Long> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){
    val count=(c.duration/500).coerceIn(2,20).toInt()
    val samples=(0..count).mapNotNull{i->
        coroutineContext.ensureActive()
        val time=(c.duration-1)*i/count
        val image=frame(ctx,c,time,64)?:return@mapNotNull null
        try{
            time to IntArray(256){j->
                val rgb=image[(j%16)*image.width/16,(j/16)*image.height/16]
                ((rgb shr 16 and 255)*30+(rgb shr 8 and 255)*59+(rgb and 255)*11)/100
            }
        }finally{image.recycle()}
    }
    visualBoundaries(samples).filter{it in 200..c.duration-200}
}
fun quality(ctx:Context,c:Clip):String{
    val im=frame(ctx,c,c.duration/2,160)?:return "无法判断，请回看"
    return try{
        var sum=0L
        var bright=0
        var edges=0L
        val count=im.width*im.height
        for(y in 0 until im.height){
            var previous=0
            for(x in 0 until im.width){
                val rgb=im[x,y]
                val luminance=((rgb shr 16 and 255)*30+(rgb shr 8 and 255)*59+(rgb and 255)*11)/100
                sum+=luminance
                if(luminance>=245)bright++
                if(x>0)edges+=abs(luminance-previous)
                previous=luminance
            }
        }
        when{
            sum/count<45->"画面偏暗"
            bright>count*.42->"可能过曝"
            edges/count<3->"细节较少，请检查清晰度"
            else->"抽查未见异常"
        }
    }finally{im.recycle()}
}
