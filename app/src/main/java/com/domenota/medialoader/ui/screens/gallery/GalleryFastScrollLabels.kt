package com.domenota.medialoader.ui.screens.gallery

import com.domenota.medialoader.core.database.DownloadEntity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Labels must match LazyVerticalGrid indices, not just date-section indices. */
internal fun galleryFastScrollLabels(rows: List<DownloadEntity>, grouped: Boolean,
    zone: ZoneId = ZoneId.systemDefault()): List<String> {
    return galleryFastScrollLabelsFromDates(rows.map {
        Instant.ofEpochMilli(it.createdAtEpochMillis).atZone(zone).toLocalDate()
    },grouped)
}

/** Reuse the days already computed by the grid's worker. */
internal fun galleryFastScrollLabelsFromDates(dates:List<java.time.LocalDate>,grouped:Boolean):List<String> {
    if(dates.isEmpty())return listOf("")
    val format=DateTimeFormatter.ofPattern("dd.MM.yyyy",Locale.ROOT)
    val labels=HashMap<java.time.LocalDate,String>()
    fun label(date:java.time.LocalDate)=labels.getOrPut(date){date.format(format)}
    return buildList(dates.size+1) {
        add(label(dates.first()))
        if(grouped) {
            val counts=LinkedHashMap<String,Int>()
            dates.forEach{val day=label(it);counts[day]=(counts[day]?:0)+1}
            counts.forEach{(day,count)->repeat(count+1){add(day)}}
        }else dates.forEach{add(label(it))}
    }
}

/** Labels for removal-only copies: every retained row already has a verified day. */
internal fun galleryLabelsFromKnownDates(ids: List<String>, sections: Map<java.time.LocalDate,List<DownloadEntity>>,
    dateById: Map<String,java.time.LocalDate>, grouped: Boolean): List<String> {
    if (ids.isEmpty()) return listOf("")
    val format = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT)
    val labels = sections.keys.associateWith { it.format(format) }
    return buildList(ids.size + sections.size + 1) {
        add(labels.getValue(dateById.getValue(ids.first())))
        if (grouped) sections.forEach { (day, rows) -> repeat(rows.size + 1) { add(labels.getValue(day)) } }
        else ids.forEach { add(labels.getValue(dateById.getValue(it))) }
    }
}
