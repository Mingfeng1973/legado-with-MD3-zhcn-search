package io.legado.app.feature.opds.model

import androidx.annotation.Keep
import androidx.compose.runtime.Immutable

/** OPDS 服务器：内置 CBETA 或用户自己添加的地址。 */
@Keep
@Immutable
data class OpdsServer(
    val name: String = "",
    val url: String = "",
)
