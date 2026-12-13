package com.domenota.medialoader.core.model

/** The single Russian quantity policy for UI and notification text. */
internal enum class RussianQuantity(val one:String,val few:String,val many:String,val genitiveOne:String) {
    FILE("файл","файла","файлов","файла"),
    OBJECT("объект","объекта","объектов","объекта"),
    TRACK("трек","трека","треков","трека"),
    PHOTO("фото","фото","фото","фото"),
    GROUP("группа","группы","групп","группы"),
    ERROR("ошибка","ошибки","ошибок","ошибки"),
    CATEGORY("категория","категории","категорий","категории"),
    TYPE("тип","типа","типов","типа"),
    TASK("задача","задачи","задач","задачи"),
    DAY("день","дня","дней","дня"),
    IMAGE("изображение","изображения","изображений","изображения"),
    FOLDER("папка","папки","папок","папки"),
    LINK("ссылка","ссылки","ссылок","ссылки"),
    PUBLICATION("публикация","публикации","публикаций","публикации");
    fun form(n:Long):String {
        require(n>=0)
        return when {
            n%100 in 11L..14L->many
            n%10==1L->one
            n%10 in 2L..4L->few
            else->many
        }
    }
    fun singular(n:Long):Boolean {
        require(n>=0)
        return n%10==1L&&n%100!=11L
    }
    fun count(n:Long)="$n ${form(n)}"
    fun count(n:Int)=count(n.toLong())
    fun genitive(n:Long)="$n ${if(singular(n))genitiveOne else many}"
    fun genitive(n:Int)=genitive(n.toLong())
    fun ratio(done:Long,total:Long)="$done из ${genitive(total)}"
    fun ratio(done:Int,total:Int)=ratio(done.toLong(),total.toLong())
    fun action(n:Long,singularVerb:String,pluralVerb:String)="${if(singular(n))singularVerb else pluralVerb} ${count(n)}"
    fun action(n:Int,singularVerb:String,pluralVerb:String)=action(n.toLong(),singularVerb,pluralVerb)
}

/** Existing public count-label API delegates to the same rules as task notifications. */
object RussianCounts {
    fun files(n:Int)=RussianQuantity.FILE.count(n)
    fun files(n:Long)=RussianQuantity.FILE.count(n)
    fun tracks(n:Int)=RussianQuantity.TRACK.count(n)
    fun links(n:Int)=RussianQuantity.LINK.count(n)
}
