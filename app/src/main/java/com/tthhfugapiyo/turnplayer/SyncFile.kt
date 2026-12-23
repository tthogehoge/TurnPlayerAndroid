package com.tthhfugapiyo.turnplayer

import android.content.Context
import android.net.Uri
import androidx.preference.PreferenceManager
import org.json.JSONObject

const val SYNC_FILE = "sync_file"
const val SAVE_UPDATED = "updated"

/** 再生中の回。key はファイル名や配信日時の14桁(JST)で、端末間の対応付けに使う */
data class SyncEpisode(val name: String, val key: String)

/** 同期ファイルの内容。pos は秒、updated は UNIX 秒 */
data class SyncPosition(val episode: SyncEpisode, val pos: Double, val updated: Double)

/** 同期ファイル(JSON)の読み書き。Drive などは時間がかかるのでメインスレッドで呼ばないこと */
object SyncFile {
    private fun uri(context: Context): Uri? {
        val value = PreferenceManager.getDefaultSharedPreferences(context).getString(SYNC_FILE, "")
        return if (value.isNullOrEmpty()) null else Uri.parse(value)
    }

    fun read(context: Context): SyncPosition? {
        val uri = uri(context) ?: return null
        return try {
            val text = context.contentResolver.openInputStream(uri)?.use {
                it.readBytes().toString(Charsets.UTF_8)
            } ?: return null
            val json = JSONObject(text)
            SyncPosition(
                SyncEpisode(json.optString("name"), json.optString("key")),
                json.getDouble("pos"),
                json.getDouble("updated")
            )
        } catch (e: Exception) {
            // 未作成(空)や壊れたファイルは無視する
            e.printStackTrace()
            null
        }
    }

    fun write(context: Context, position: SyncPosition) {
        val uri = uri(context) ?: return
        try {
            val json = JSONObject()
                .put("version", 1)
                .put("name", position.episode.name)
                .put("key", position.episode.key)
                .put("pos", position.pos)
                .put("updated", position.updated)
                .put("device", "android")
            // "wt": 前の内容が長くても末尾にゴミが残らないように切り詰める
            context.contentResolver.openOutputStream(uri, "wt")?.use {
                it.write((json.toString() + "\n").toByteArray(Charsets.UTF_8))
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
