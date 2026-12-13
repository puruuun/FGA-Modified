package io.github.fate_grand_automata.scripts.capture

// app/src/androidTest/java/io/github/fate_grand_automata/qa/suites/CaptureProbeCase.kt, native/fga-capture/src/timing.rs
object CaptureTimingBodies {
    const val BATTLE_ROWS = 60

    fun login(servants: Int) =
        """{"response":[{"nid":"login","resCode":"00","success":{"addFriendPoint":0}}],"cache":{"replaced":{""" +
            """"userGame":[{"userId":"7001","name":"Probe","exp":100,"qp":1000,"freeStone":3,"actMax":140,""" +
            """"actRecoverAt":1800000000}],""" +
            """"userItem":[{"userId":"7001","itemId":100,"num":10}],"userSvt":[""" +
            (1..servants).joinToString(",") {
                """{"userId":"7001","id":${5000 + it},"svtId":${100100 + it % 400},""" +
                    """"lv":${it % 120},"exp":${it * 37},""" +
                    """"limitCount":4,""" +
                    """"skillLv1":10,"skillLv2":9,"skillLv3":8,"treasureDeviceLv1":1,"hp":${1000 + it},"atk":${900 + it},"createdAt":1700000000}"""
            } +
            """]},"serverTime":1800000000}}"""

    private fun follower(user: Int) =
        """{"userId":"$user","userName":"Friend $user","userLv":150,"mainSupportDeckIds":[1],""" +
            """"userSvtLeaderHash":[""" + (1..8).joinToString(",") { deck ->
                """{"supportDeckId":$deck,"classId":$deck,"svtId":${100100 + user % 300},""" +
                    """"lv":90,"treasureDeviceLv":1,""" +
                    """"skillLv1":10,""" +
                    """"skillLv2":9,"skillLv3":8,"appendPassiveSkill":[{"skillId":3001000,"skillLv":10}],""" +
                    """"equipTarget1":{"svtId":9400340,"limitCount":4,"lv":100},"updatedAt":1799990000}"""
            } + "]}"

    fun friendTop(friends: Int) =
        """{"response":[{"nid":"friend","resCode":"00"}],"cache":{"replaced":{"tblFriend":[""" +
            (1..friends).joinToString(",") { """{"userId":"7001","friendId":"${80000 + it}","status":3}""" } +
            """]},"updated":{"otherUserGame":[""" + (1..friends).joinToString(",") { follower(80000 + it) } +
            """],"userGame":[{"userId":"7001","name":"Probe"}]},"serverTime":1800000050}}"""

    fun battleResult(rows: Int) =
        """{"response":[{"nid":"battle_result","resCode":"00","success":{"battleResult":1,"phaseClearQp":1500,""" +
            """"firstClearRewardQp":0,"resultDropInfos":[""" +
            (1..rows).joinToString(",") {
                """{"type":1,"objectId":${6500 + it},"num":${1 + it % 3},"limitCount":0,"lv":0,"rarity":0,"isRare":false,"originalNum":1}"""
            } +
            """],"oldUserGame":[{"userId":"7001","name":"Probe","lv":150,"exp":1000000,"qp":1000,"actMax":140,""" +
            """"actRecoverAt":1800000000}],""" +
            """"oldUserSvtCollection":[""" +
            (1..6).joinToString(",") {
                """{"userId":"7001","svtId":${100100 + it},"friendship":${1000 * it},"friendshipRank":5,"status":1}"""
            } +
            """],"oldUserSvt":[""" +
            (1..6).joinToString(",") {
                """{"userId":"7001","id":${5000 + it},"svtId":${100100 + it},"lv":90,"exp":${it * 37},"limitCount":4}"""
            } +
            """],"myDeck":{"svts":[""" +
            (1..6).joinToString(",") {
                """{"id":$it,"userSvtId":${5000 + it},"userSvtEquipIds":[${9000 + it}],"isFollowerSvt":false,"npcFollowerSvtId":0}"""
            } +
            """]}}}],"cache":{"updated":{"userItem":[""" +
            (1..rows).joinToString(",") { """{"userId":"7001","itemId":${6500 + it},"num":${it * 3}}""" } +
            """],"userSvt":[""" +
            (1..6).joinToString(",") {
                """{"userId":"7001","id":${5000 + it},"svtId":${100100 + it},"lv":90,"exp":${it * 41},"limitCount":4,"hp":${10000 + it},"atk":${9000 + it}}"""
            } +
            """],"userQuest":[{"userId":"7001","questId":94000001,"questPhase":1,"clearNum":10,"challengeNum":10,""" +
            """"isEternalOpen":false,"keyCountRemain":0}],""" +
            """"userGame":[{"userId":"7001","name":"Probe","lv":150,"exp":1000100,"qp":2500,"actMax":140,"actRecoverAt":1800000300}]},"serverTime":1800000000}}"""
}
