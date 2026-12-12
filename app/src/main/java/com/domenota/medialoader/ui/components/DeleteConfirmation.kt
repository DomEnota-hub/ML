package com.domenota.medialoader.ui.components

import com.domenota.medialoader.core.model.RussianQuantity

internal fun deleteSelectionTitle(count: Int): String = if (count == 1) "Удалить выбранный объект?" else {
    val adjective = if (RussianQuantity.OBJECT.singular(count.toLong())) "выбранный" else "выбранные"
    "Удалить $adjective ${RussianQuantity.OBJECT.count(count)}?"
}
