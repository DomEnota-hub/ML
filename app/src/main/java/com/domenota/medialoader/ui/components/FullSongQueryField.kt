package com.domenota.medialoader.ui.components

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

/** Both providers use the same explicit semantic ink, regardless of inherited
 * recognition/preview TextStyle or the accent of the dialog which opened them. */
internal fun fullSongQueryTextStyle(inherited:TextStyle,ink:Color):TextStyle = inherited.copy(color=ink)

@Composable
internal fun FullSongQueryField(value:String,onValueChange:(String)->Unit,label:String,modifier:Modifier=Modifier) {
    val colors=MaterialTheme.colorScheme
    OutlinedTextField(value=value,onValueChange=onValueChange,modifier=modifier,
        label={Text(label)},singleLine=true,
        textStyle=fullSongQueryTextStyle(LocalTextStyle.current,colors.onSurface),
        colors=OutlinedTextFieldDefaults.colors(
            focusedTextColor=colors.onSurface,unfocusedTextColor=colors.onSurface,
            focusedBorderColor=colors.primary,unfocusedBorderColor=colors.outline,
            focusedLabelColor=colors.primary,unfocusedLabelColor=colors.onSurfaceVariant,
            cursorColor=colors.primary))
}
