package com.domenota.medialoader.data.playback

/** Pure permutation of existing queue items. Only move a contiguous suffix
 * block towards its final prefix position; all indices are post-removal-safe. */
internal object SourceQueueOrder {
    data class Move(val from:Int,val count:Int,val to:Int)
    fun folderSource(folder:String):String="folder:"+java.security.MessageDigest.getInstance("SHA-256")
        .digest(folder.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 0xff)}
    fun <T> moves(actual:List<T>,desired:List<T>):List<Move>? {
        if(actual.size!=desired.size||actual.toSet().size!=actual.size||desired.toSet()!=actual.toSet())return null
        val current=actual.toMutableList()
        val result=ArrayList<Move>()
        var target=0
        while(target<desired.size){
            if(current[target]==desired[target]){target++;continue}
            val from=current.indexOf(desired[target])
            if(from<=target)return null
            var count=1
            while(from+count<current.size&&target+count<desired.size&&current[from+count]==desired[target+count])count++
            val block=current.subList(from,from+count).toList()
            current.subList(from,from+count).clear()
            current.addAll(target,block)
            result+=Move(from,count,target)
            target+=count
        }
        return result
    }
}
