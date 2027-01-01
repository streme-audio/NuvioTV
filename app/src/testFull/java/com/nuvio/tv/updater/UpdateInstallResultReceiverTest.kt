package com.nuvio.tv.updater

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import java.io.File
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UpdateInstallResultReceiverTest {

    private val context = mockk<Context>(relaxed = true)
    private val apkFile = File.createTempFile("update", ".apk")

    @Before
    fun setUp() {
        mockkObject(ApkInstaller, UpdateRelaunchReceiver.Companion)
        every { ApkInstaller.install(any(), any(), any(), any()) } returns Unit
        every { ApkInstaller.launchSystemInstaller(any(), any()) } returns Unit
        UpdateInstallProgress.start()
    }

    @After
    fun tearDown() {
        unmockkObject(ApkInstaller, UpdateRelaunchReceiver.Companion)
        UpdateInstallProgress.finish()
        apkFile.delete()
    }

    @Test
    fun `a cancelled install is not asked again`() {
        receive(PackageInstaller.STATUS_FAILURE_ABORTED)

        verify(exactly = 0) { ApkInstaller.install(any(), any(), any(), any()) }
        verify(exactly = 0) { ApkInstaller.launchSystemInstaller(any(), any()) }
        assertFalse(UpdateInstallProgress.installing.value)
        verify(exactly = 1) { UpdateRelaunchReceiver.cancelReopen(context) }
    }

    @Test
    fun `an abandoned background install leaves the button of a user install alone`() {
        receive(PackageInstaller.STATUS_FAILURE_ABORTED, background = true)

        assertTrue(UpdateInstallProgress.installing.value)
    }

    @Test
    fun `a failed install is retried without dex metadata`() {
        receive(PackageInstaller.STATUS_FAILURE)

        verify(exactly = 1) { ApkInstaller.install(context, apkFile.absoluteFile, false, false) }
    }

    /** Delivers the result of a session that carried dex metadata. */
    private fun receive(status: Int, background: Boolean = false) {
        val intent = mockk<Intent>()
        every { intent.getIntExtra(PackageInstaller.EXTRA_STATUS, any()) } returns status
        every { intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, any()) } returns 1
        every { intent.getBooleanExtra("com.nuvio.tv.updater.BACKGROUND", any()) } returns background
        every { intent.getBooleanExtra("com.nuvio.tv.updater.WITH_DEX_METADATA", any()) } returns true
        every { intent.getStringExtra("com.nuvio.tv.updater.APK_PATH") } returns apkFile.absolutePath
        every { intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) } returns null

        UpdateInstallResultReceiver().onReceive(context, intent)
    }
}
