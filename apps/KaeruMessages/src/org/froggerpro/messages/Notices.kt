// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.messages

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person as Speaker
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import org.froggerpro.messages.core.Texts

object Notices {
    /** The chat on the screen right now. Its messages need no notification. */
    @Volatile var open = 0L

    private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java).also {
        it.createNotificationChannel(NotificationChannel("messages", "New messages", NotificationManager.IMPORTANCE_HIGH))
        it.createNotificationChannel(NotificationChannel("failed", "Not sent", NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun clear(c: Context, chat: Long) = manager(c).run { cancel("new", chat.toInt()); cancel("failed", chat.toInt()) }

    private fun openChat(c: Context, chat: Long) = PendingIntent.getActivity(
        c, 0, Intent(c, MainActivity::class.java).setAction("open").setData(Uri.parse("kaeru-messages:$chat")), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun button(c: Context, chat: Long, action: String, label: String, code: String? = null, input: RemoteInput? = null): Notification.Action {
        val intent = Intent(c, Results::class.java).setAction(action).setData(Uri.parse("kaeru-messages:$chat/")).putExtra("code", code)
        val kind = if (input != null) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE
        return Notification.Action.Builder(Icon.createWithResource(c, R.drawable.ic_notice), label, PendingIntent.getBroadcast(c, 0, intent, kind or PendingIntent.FLAG_UPDATE_CURRENT))
            .apply { if (input != null) addRemoteInput(input) }
            .setAuthenticationRequired(action != Results.READ) // nobody answers in your name on a locked phone
            .build()
    }

    fun show(c: Context, chat: Long) {
        if (open == chat) { Store.setRead(c, chat); return }
        if (Store.isMarked(c, "muted", chat)) return
        val new = Store.items(c, chat, 20).filter { !it.mine && it.unread }.reversed()
        if (new.isEmpty()) return
        val people = Store.peopleOf(c, chat)
        val hide = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("hide", 0)
        val plain = Notification.Builder(c, "messages").setSmallIcon(R.drawable.ic_notice).setColor(0xFF17C27B.toInt()).setContentTitle("New message").setCategory(Notification.CATEGORY_MESSAGE)
        val n = Notification.Builder(c, "messages").setSmallIcon(R.drawable.ic_notice).setColor(0xFF17C27B.toInt())
            .setCategory(Notification.CATEGORY_MESSAGE).setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(plain.build())
            .setContentIntent(openChat(c, chat)).setAutoCancel(true).setWhen(new.last().date).setShowWhen(true)
        if (hide == 2) n.setContentTitle("New message")
        else if (hide == 1) n.setContentTitle(people.joinToString { it.label }).setContentText("New message")
        else {
            val style = Notification.MessagingStyle(Speaker.Builder().setName("You").build())
            if (people.size > 1) style.setConversationTitle(people.joinToString { it.label }).isGroupConversation = true
            for (m in new) style.addMessage(short(m), m.date, Speaker.Builder().setName(m.from?.label ?: "Unknown sender").build())
            n.setStyle(style)
            Texts.code(new.last().text)?.let { n.addAction(button(c, chat, Results.COPY, "Copy $it", code = it)) }
        }
        if (people.all { Texts.recipient(it.address) != null }) {
            n.addAction(button(c, chat, Results.REPLY, "Reply", input = RemoteInput.Builder("text").setLabel("Reply").build()))
        }
        n.addAction(button(c, chat, Results.READ, "Mark as read"))
        manager(c).notify("new", chat.toInt(), n.build())
    }

    private fun short(m: Item) = m.text.take(1000).ifBlank { if (m.state == State.WAITING || m.state == State.FETCHING) "Picture message, tap to fetch it" else "Picture message" }

    fun failed(c: Context, chat: Long) {
        if (open == chat) return
        manager(c).notify("failed", chat.toInt(), Notification.Builder(c, "failed").setSmallIcon(R.drawable.ic_notice).setColor(0xFF17C27B.toInt())
            .setContentTitle("Message not sent").setContentText("Tap to open it and try again").setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(openChat(c, chat)).setAutoCancel(true).build())
    }
}
