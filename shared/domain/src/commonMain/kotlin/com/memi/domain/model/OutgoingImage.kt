package com.memi.domain.model

/**
 * 用户这一轮发出去的一张图。
 *
 * 两个字段缺一不可：
 * - [block] 负责落库，存的是 filesDir 下的相对路径，重启后气泡还能画出来；
 * - [dataUrl] 负责发给模型，是内联的 base64，模型服务读不到设备上的文件。
 *
 * 只留路径的话模型看不见图；只留 dataUrl 的话数据库会被几十 KB 的字符串撑大，
 * 而且旧图一多就再也删不掉。
 */
data class OutgoingImage(
    val block: MessageBlock.Image,
    val dataUrl: String,
) {
    companion object {
        const val DATA_URL_PREFIX = "data:image/jpeg;base64,"

        /** 把一段已经编码好的 base64 包成 data URL。 */
        fun dataUrlOf(base64: String): String = DATA_URL_PREFIX + base64
    }
}
