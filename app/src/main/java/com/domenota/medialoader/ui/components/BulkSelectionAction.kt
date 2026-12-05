package com.domenota.medialoader.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun BulkSelectionAction(label:String,description:String,modifier:Modifier,enabled:Boolean,onClick:()->Unit,
    danger:Boolean=false,icon:@Composable ()->Unit) {
    val tint=if(danger)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Column(modifier.heightIn(min=48.dp).clip(RoundedCornerShape(10.dp))
        .semantics{contentDescription=description}.clickable(enabled=enabled,onClick=onClick)
        .alpha(if(enabled)1f else .38f).padding(vertical=4.dp),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(3.dp)){
        CompositionLocalProvider(LocalContentColor provides tint){icon()}
        Text(label,color=tint,fontSize=10.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}
