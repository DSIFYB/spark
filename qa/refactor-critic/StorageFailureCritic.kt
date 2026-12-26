package dev.lumen.chat

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.nio.file.Files

/** Storage failure gates through the exact release ChatStore. No real user data. */
private object CriticResolver : ContentResolver() {
    override fun getType(uri: Uri): String? = error("No SAF")
    override fun query(uri: Uri, projection: Array<String>?, selection: String?,
        selectionArgs: Array<String>?, sortOrder: String?): Cursor? = error("No SAF")
    override fun openInputStream(uri: Uri): InputStream? = error("No SAF")
}

internal class CriticStorageFixture(val root: File) {
    private val cache = File(root,"cache").apply { mkdirs() }
    val data = File(root,"lumen_local_v1")
    val context = Context(root,cache,CriticResolver)
    fun store() = ChatStore(context)
}

fun main() {
    var failing = 0
    fun gate(name: String, run: (CriticStorageFixture) -> Unit) {
        val root = Files.createTempDirectory("spark-refactor-critic").toFile()
        try {
            run(CriticStorageFixture(root))
            println("PASS $name")
        } catch (e: Exception) {
            failing++
            println("FAIL $name: ${e.message}")
        } finally {
            root.deleteRecursively()
        }
    }

    gate("S1 single damaged chat does not hide intact chats or delete bytes") { f ->
        val store = f.store()
        val healthy = store.newChat().copy(title = "Healthy", draft = "Unsaved text")
        store.saveChat(healthy)
        val damaged = store.newChat()
        val file = File(f.data, "chats/${damaged.id}.json")
        file.writeText("{ \"messages\": [")
        val brokenBytes = file.readBytes()
        val list = f.store().listChats()
        check(list.any { it.id == healthy.id && it.draft == healthy.draft })
        check(file.readBytes().contentEquals(brokenBytes))
    }

    gate("S2 absent project metadata fails closed, memberships recover without rewriting chats") { f ->
        val store = f.store()
        val healthy = store.newChat()
        val project = store.newProject("Private fixture project")
        val chat = store.newChat(project.id).copy(draft = "Private project fixture")
        store.saveChat(chat)
        val file = File(f.data, "projects/${project.id}.json")
        val moved = File(f.root,"temporarily-unavailable-project.json")
        check(file.renameTo(moved))
        val chatFile = File(f.data, "chats/${chat.id}.json")
        val expectedBytes = chatFile.readBytes()
        val fromNewStore = f.store()
        val inbox = fromNewStore.listChats(null)
        check(inbox.any { it.id == healthy.id })
        check(inbox.none { it.id == chat.id }) { "Missing project chat was presented in Inbox" }
        val byId = fromNewStore.getChat(chat.id)
        check(byId == null || byId.projectId == project.id) { "By-ID read silently stripped project scope" }
        check(chatFile.readBytes().contentEquals(expectedBytes))
        check(moved.renameTo(file))
        check(f.store().listChats(project.id).any { it.id == chat.id && it.draft == chat.draft })
    }

    check(failing == 0) { "$failing storage failure gates failed" }
}
