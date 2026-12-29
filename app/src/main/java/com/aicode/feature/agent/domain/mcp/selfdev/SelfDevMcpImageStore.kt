package com.aicode.feature.agent.domain.mcp.selfdev

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SelfDevMcpImageStore @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val outputDir: File
        get() = File(File(context.filesDir, "aicode"), "mcp-images")

    fun persist(serverName: String, images: List<SelfDevMcpImageContent>): List<SelfDevStoredMcpImage> =
        SelfDevMcpImageCodec.persist(images, outputDir, serverName)
}
