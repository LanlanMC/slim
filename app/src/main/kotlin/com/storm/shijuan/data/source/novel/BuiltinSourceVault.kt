package com.storm.shijuan.data.source.novel

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 内置官方书源加密保险箱。
 * 对精心适配逆向挖掘出的源站规则、防屏蔽头与直通路径进行 AES-128-CBC 强力混淆加密，
 * 防止被反编译逆向工具提取明文规则与域名。
 */
object BuiltinSourceVault {

    private val K_PARTS = byteArrayOf(
        0x53, 0x68, 0x69, 0x6a, 0x75, 0x61, 0x6e, 0x53,
        0x65, 0x63, 0x72, 0x65, 0x74, 0x32, 0x30, 0x32,
    )
    private val IV_PARTS = byteArrayOf(
        0x53, 0x74, 0x6f, 0x72, 0x6d, 0x53, 0x6e, 0x6f,
        0x77, 0x49, 0x56, 0x5f, 0x32, 0x30, 0x32, 0x36,
    )

    private const val PAYLOAD = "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"

    fun load(): List<Source> {
        return runCatching {
            val encryptedBytes = runCatching {
                java.util.Base64.getDecoder().decode(PAYLOAD)
            }.getOrElse {
                android.util.Base64.decode(PAYLOAD, android.util.Base64.DEFAULT)
            }
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            val keySpec = SecretKeySpec(K_PARTS, "AES")
            val ivSpec = IvParameterSpec(IV_PARTS)
            cipher.init(Cipher.DECRYPT_MODE, keySpec, ivSpec)
            val compressed = cipher.doFinal(encryptedBytes)

            val jsonStr = GZIPInputStream(ByteArrayInputStream(compressed)).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val arr = JSONArray(jsonStr)
            val list = ArrayList<Source>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(parseSource(o))
            }
            list
        }.getOrElse {
            it.printStackTrace()
            emptyList()
        }
    }

    private fun parseSource(o: JSONObject): Source {
        val searchObj = o.optJSONObject("search")
        val searchRule = if (searchObj != null) {
            val fieldsMap = mutableMapOf<String, String>()
            searchObj.optJSONObject("fields")?.let { fo ->
                fo.keys().forEach { k -> fieldsMap[k] = fo.optString(k) }
            }
            val extraUrlsList = mutableListOf<String>()
            searchObj.optJSONArray("extraUrls")?.let { eu ->
                for (j in 0 until eu.length()) extraUrlsList.add(eu.optString(j))
            }
            SearchRule(
                url = searchObj.optString("url"),
                method = searchObj.optString("method", "GET"),
                body = searchObj.optString("body"),
                list = searchObj.optString("list"),
                fields = fieldsMap,
                auto = searchObj.optBoolean("auto", false),
                extraUrls = extraUrlsList,
                keyCharset = searchObj.optString("keyCharset", "utf-8"),
            )
        } else null

        val detailObj = o.optJSONObject("detail")
        val detailRule = if (detailObj != null) {
            DetailRule(
                name = detailObj.optString("name"),
                author = detailObj.optString("author"),
                cover = detailObj.optString("cover"),
                intro = detailObj.optString("intro"),
            )
        } else null

        val tocObj = o.optJSONObject("toc")
        val tocRule = if (tocObj != null) {
            TocRule(
                list = tocObj.optString("list"),
                name = tocObj.optString("name", "@text"),
                url = tocObj.optString("url", "@href"),
                page = tocObj.optString("page"),
                link = tocObj.optString("link"),
                skip = tocObj.optString("skip"),
                volume = tocObj.optString("volume"),
                skipVolume = tocObj.optString("skipVolume"),
                nextPage = tocObj.optString("nextPage"),
                maxPages = tocObj.optInt("maxPages", 50),
            )
        } else null

        val contentObj = o.optJSONObject("content")
        val contentRule = if (contentObj != null) {
            ContentRule(
                body = contentObj.optString("body"),
                next = contentObj.optString("next"),
            )
        } else null

        val reqObj = o.optJSONObject("requestProfile")
        val reqProfile = if (reqObj != null) {
            val ehMap = mutableMapOf<String, String>()
            reqObj.optJSONObject("extraHeaders")?.let { eho ->
                eho.keys().forEach { k -> ehMap[k] = eho.optString(k) }
            }
            SourceRequestProfile(
                userAgent = reqObj.optString("userAgent"),
                accept = reqObj.optString("accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"),
                referer = reqObj.optString("referer"),
                cookie = reqObj.optString("cookie"),
                deviceType = reqObj.optString("deviceType", "AUTO"),
                extraHeaders = ehMap,
            )
        } else null

        val mirrorsList = mutableListOf<String>()
        o.optJSONArray("mirrors")?.let { ma ->
            for (j in 0 until ma.length()) mirrorsList.add(ma.optString(j))
        }

        return Source(
            id = o.optString("id"),
            name = o.optString("name"),
            group = o.optString("group"),
            base = o.optString("base"),
            mirrors = mirrorsList,
            charset = o.optString("charset", "utf-8"),
            status = o.optString("status", "local"),
            note = o.optString("note"),
            search = searchRule,
            detail = detailRule,
            toc = tocRule,
            content = contentRule,
            apiKind = o.optString("apiKind"),
            enabledByDefault = if (o.optString("id") == "esjzone") false else o.optBoolean("enabledByDefault", false),
            probeKeyword = o.optString("probeKeyword"),
            probeUrl = o.optString("probeUrl"),
            probeMode = o.optString("probeMode", "SEARCH"),
            userAgent = o.optString("userAgent"),
            renderMode = o.optString("renderMode", "HTTP"),
            requestProfile = reqProfile,
        )
    }
}
