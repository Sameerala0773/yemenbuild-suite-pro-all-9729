package com.aistudio.mobile.data.local

import com.aistudio.mobile.data.models.ChatMessage
import com.aistudio.mobile.data.models.PromptSession
import org.json.JSONArray
import org.json.JSONObject

object JsonExporter {
    fun exportSession(session: PromptSession, messages: List<ChatMessage>): String {
        val root = JSONObject().apply {
            put("id", session.id)
            put("title", session.title)
            put("modelId", session.modelId)
            put("totalTokens", session.totalTokens)
            put("createdAt", session.createdAt)
            put("updatedAt", session.updatedAt)
            val arr = JSONArray()
            messages.forEach { msg ->
                arr.put(JSONObject().apply {
                    put("role", msg.role.apiValue)
                    put("text", msg.text)
                    put("tokenCount", msg.tokenCount)
                    put("timestamp", msg.timestamp)
                    put("modelId", msg.modelId)
                })
            }
            put("messages", arr)
        }
        return root.toString(2)
    }
}
