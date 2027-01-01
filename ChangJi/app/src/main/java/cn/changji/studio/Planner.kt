package cn.changji.studio

object Planner {
    private fun value(text:String):Long {
        text.toLongOrNull()?.let{return it.coerceAtMost(86400)}
        val parts=text.replace('两','二').split("十")
        fun digit(x:String)="零一二三四五六七八九".indexOf(x).coerceAtLeast(0).toLong()
        return if(parts.size==2)(if(parts[0].isBlank())1 else digit(parts[0]))*10+digit(parts[1]) else digit(parts[0])
    }
    fun time(input:String):Goal {
        val amount="""半|\d+|[零一二三四五六七八九十两]+"""
        val matches=Regex("""($amount)\s*(分钟|分|秒钟|秒)(?:(?<=分|钟)\s*($amount)\s*秒钟?)?""")
        fun millis(v:String)=if(v=="半")500L else value(v)*1000
        var goal=Goal()
        input.split(Regex("[，,、。！？!?\n]")).forEach{part->
            matches.findAll(part).forEach{m->
                val before=part.take(m.range.first)
                val after=part.drop(m.range.last+1)
                val source=Regex("拍了$|录了$|(?:素材|原片|活动时长|持续|全程|比赛时长).{0,5}$").containsMatchIn(before.trimEnd())
                val goalVerb=Regex("(剪成?|做成?|成片|输出|改成|控制在).{0,4}$").containsMatchIn(before)
                if((!source||goalVerb)&&!Regex("""^\s*的?(素材|原片)""").containsMatchIn(after)){
                    val n=millis(m.groupValues[1])
                    val ms=if(m.groupValues[2].startsWith("分"))n*60+millis(m.groupValues[3]) else n
                    if(ms in 1..86400000)goal=Goal(when {
                        Regex("以内|上限|不超过|至多|最多|以下").containsMatchIn(part)->Limit.MAX
                        Regex("精确|恰好|正好|必须").containsMatchIn(part)->Limit.EXACT
                        else->Limit.APPROX
                    },ms)
                }
            }
        }
        return goal
    }
    fun parse(raw:String):Idea {
        val clauses=raw.split(Regex("[，,。！？!?\\n]")).map{it.trim()}.filter{it.isNotBlank()}
        val topics=clauses.filterNot{Regex("^(?:我想|我要|想)?(?:突出|重点|聚焦|想留下|主要拍|剪|做成|成片|时长|素材|原片|改成|不超过|控制在)").containsMatchIn(it)}
        val topic=(topics.firstOrNull{Regex("^(我在|我想|我要|正在|想)?(拍|记录)").containsMatchIn(it)}
            ?:topics.firstOrNull{time(it).type==Limit.AUTO}?:topics.firstOrNull().orEmpty())
            .replace(Regex("^(?:这是|我在|我想|我要|正在|只想|想)?(?:拍摄(?!影)|拍一段|记录一下|记录|拍)?"),"")
            .replace(Regex("(?:半|[一二两三四五六七八九十0-9]+)(?:分钟|秒).*"),"")
            .trim().take(28).ifEmpty{"日常记录"}
        val focus=Regex("""(?:突出|重点是|重点拍|聚焦|想留下|主要拍)\s*([^。，,！\n]+)""").find(raw)?.groupValues?.get(1)
            ?:if("作品" in raw)"作品" else "现场氛围"
        return Idea(raw,topic,focus.take(24),time(raw))
    }
    fun alternative(shot:Shot):Shot{
        val replacement=when{
            Regex("比赛|动作|赛前|赛后").containsMatchIn(shot.name)->Shot("赛场余韵","拍空场、球网或器材，避开可识别的人脸","近景","补充比赛环境，不能代替关键动作证据")
            Regex("合影|毕业|离校").containsMatchIn(shot.name)->Shot("毕业纪念物","拍学位帽或花束，避开姓名和证件","特写","用物件交代毕业场景")
            Regex("交流|告别|聚餐").containsMatchIn(shot.name)->Shot("桌面细节","拍餐具与食物，避开人物与私人信息","特写","不用出镜也能保留聚会氛围")
            else->Shot("现场物件","选一个有代表性的物件，避开人脸与个人信息","特写","以细节补充现场氛围")
        }
        return replacement.copy(manual=true)
    }
    fun suggest(idea:Idea):List<Shot>{
        val text=idea.topic+" "+idea.focus
        val shots=when{
            Regex("比赛|球赛|运动会").containsMatchIn(text)->listOf(
                Shot("赛场全景","让场地和双方位置一起入镜","全景","交代比赛环境"),
                Shot("赛前准备","跟到选手完成热身动作"),
                Shot("关键动作","跟住一次完整攻防，拍到动作结束","中景","保留不可重现的瞬间",repeatable=false),
                Shot("赛后反应","留下队友相互鼓励的画面","近景","记录情绪"))
            Regex("聚会|聚餐|聚一聚").containsMatchIn(text)->listOf(
                Shot("餐桌布置","带到桌面和周围环境","全景","交代聚会地点"),
                Shot("朋友交流","征得同意再拍，等一句话说完","中景","留下自然互动"),
                Shot("告别","从挥手拍到走远","远景","保留告别过程",repeatable=false))
            Regex("毕业|离校").containsMatchIn(text)->listOf(
                Shot("校园地标","退后两步，拍全校门和环境","全景","交代地点"),
                Shot("整理学位服","靠近拍流苏和衣领","特写","保留毕业细节"),
                Shot("合影瞬间","让大家入镜，拍到合影结束","全景","记录相聚",repeatable=false),
                Shot("离校背影","拍到大家走出画面","远景","交代结束"))
            Regex("展|招新|作品|摄影社").containsMatchIn(text)->listOf(
                Shot("展台全貌","退后两步，拍全展台和招牌","全景","交代地点"),
                Shot("作品全貌","让整幅作品入镜，稳住再停"),
                Shot("展品细节","靠近一点，拍清作品的纹理","特写","呈现作品质感"),
                Shot("观众看展","从背后拍，带到手里的作品","中景","表现现场反应"))
            else->listOf(Shot("环境全貌","带到周围环境，稳住再停","全景","交代地点"),
                Shot("拍摄主体","把主体放在画面中央，拍完一个动作"),
                Shot("现场细节","靠近拍到细节清晰","特写","补充近景"))
        }
        return if(idea.focus.isNotBlank()&&idea.focus!="现场氛围"&&shots.none{idea.focus in it.name})
            shots.dropLast(1)+Shot(idea.focus,"围绕"+idea.focus+"，保留完整过程","近景","呈现你指定的重点")+shots.last()
        else shots
    }
}
