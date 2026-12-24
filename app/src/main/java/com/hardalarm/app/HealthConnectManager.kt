package com.hardalarm.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Instant

enum class HealthConnectStatus {
    AVAILABLE_GRANTED,
    AVAILABLE_NEED_PERMISSION,
    UPDATE_REQUIRED,
    UNAVAILABLE
}

object HealthConnectManager {

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val requiredPermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(HeartRateRecord::class)
    )

    fun createPermissionContract() =
        PermissionController.createRequestPermissionResultContract()

    fun isSdkAvailable(context: Context): Boolean {
        return try {
            HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun getStatus(context: Context): HealthConnectStatus {
        return try {
            when (HealthConnectClient.getSdkStatus(context)) {
                HealthConnectClient.SDK_AVAILABLE -> {
                    val client = HealthConnectClient.getOrCreate(context)
                    val granted = client.permissionController.getGrantedPermissions()
                    if (granted.containsAll(requiredPermissions)) {
                        HealthConnectStatus.AVAILABLE_GRANTED
                    } else {
                        HealthConnectStatus.AVAILABLE_NEED_PERMISSION
                    }
                }
                HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED ->
                    HealthConnectStatus.UPDATE_REQUIRED
                else -> HealthConnectStatus.UNAVAILABLE
            }
        } catch (_: Throwable) {
            HealthConnectStatus.UNAVAILABLE
        }
    }

    suspend fun readHeartRate(
        context: Context,
        startMillis: Long,
        endMillis: Long
    ): List<HeartRatePoint> {
        if (!isSdkAvailable(context)) return emptyList()
        if (endMillis <= startMillis) return emptyList()
        return try {
            val client = HealthConnectClient.getOrCreate(context)
            val granted = client.permissionController.getGrantedPermissions()
            if (!granted.containsAll(requiredPermissions)) return emptyList()

            val request = ReadRecordsRequest(
                recordType = HeartRateRecord::class,
                timeRangeFilter = TimeRangeFilter.between(
                    Instant.ofEpochMilli(startMillis),
                    Instant.ofEpochMilli(endMillis)
                )
            )
            val response = client.readRecords(request)
            val pts = mutableListOf<HeartRatePoint>()
            for (record in response.records) {
                for (sample in record.samples) {
                    val bpm = sample.beatsPerMinute.toInt()
                    if (bpm in 30..220) {
                        pts.add(HeartRatePoint(sample.time.toEpochMilli(), bpm))
                    }
                }
            }
            pts.sortBy { it.timestampMillis }
            pts
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun syncSessionHeartRateAsync(
        context: Context,
        sessionId: String,
        startMillis: Long,
        endMillis: Long
    ) {
        val appCtx = context.applicationContext
        ioScope.launch {
            val pts = readHeartRate(appCtx, startMillis, endMillis)
            if (pts.isNotEmpty()) {
                SleepRepository.updateSessionHeartRate(appCtx, sessionId, pts)
            }
        }
    }

    fun openInstallOrSettingsIntent(): Intent {
        return Intent(Intent.ACTION_VIEW).apply {
            data = Uri.parse("market://details?id=com.google.android.apps.healthdata")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
