// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Offers "Unlock Kaeru Pass" on login fields. The service never opens the vault itself: that happens
// in AutofillActivity, after the passphrase, and nothing stays unlocked afterwards.
package org.froggerpro.pass

import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import android.widget.RemoteViews
import java.util.concurrent.atomic.AtomicInteger
import org.froggerpro.pass.core.FormField
import org.froggerpro.pass.core.LoginForms

class PassAutofillService : AutofillService() {
    override fun onFillRequest(request: FillRequest, cancel: CancellationSignal, callback: FillCallback) {
        callback.onSuccess(runCatching { answer(request) }.getOrNull())
    }

    /** New logins are added in Pass itself. */
    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) = callback.onSuccess()

    private fun answer(request: FillRequest): FillResponse? {
        val screen = request.fillContexts.lastOrNull()?.structure ?: return null
        val app = screen.activityComponent.packageName // from Android, not from the app
        if (app == packageName) return null
        val ids = ArrayList<AutofillId>()
        val fields = ArrayList<FormField>()
        for (i in 0 until screen.windowNodeCount) collect(screen.getWindowNodeAt(i).rootViewNode, null, null, ids, fields, 0)
        val form = LoginForms.find(fields) ?: return null

        fun pick(list: List<Int>) = ArrayList(list.map { ids[it] })
        val intent = Intent(this, AutofillActivity::class.java)
            .putExtra(AutofillActivity.APP, app).putExtra(AutofillActivity.DOMAIN, form.domain).putExtra(AutofillActivity.SCHEME, form.scheme)
            .putParcelableArrayListExtra(AutofillActivity.USER, pick(form.username))
            .putParcelableArrayListExtra(AutofillActivity.PASSWORD, pick(form.password))
            .putParcelableArrayListExtra(AutofillActivity.CODE, pick(form.code))
        // A few at a time stay valid, for logins that ask for the name first and the password on the next screen.
        val open = PendingIntent.getActivity(this, COUNT.getAndIncrement() and 15, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val row = RemoteViews(packageName, R.layout.autofill_row).apply { setTextViewText(R.id.autofill_text, "Unlock Kaeru Pass") }
        @Suppress("DEPRECATION")
        val data = Dataset.Builder(row)
        for (i in form.all) data.setValue(ids[i], null)
        data.setAuthentication(open.intentSender)
        return FillResponse.Builder().addDataset(data.build()).build()
    }

    private fun collect(
        node: AssistStructure.ViewNode, domainAbove: String?, schemeAbove: String?,
        ids: MutableList<AutofillId>, out: MutableList<FormField>, depth: Int,
    ) {
        if (depth > MAX_DEPTH || out.size >= MAX_FIELDS) return
        val own = node.webDomain?.ifBlank { null }
        val domain = own ?: domainAbove
        val scheme = if (own == null) schemeAbove else if (Build.VERSION.SDK_INT >= 28) node.webScheme else null
        val id = node.autofillId
        val html = node.htmlInfo
        val attrs = html?.attributes.orEmpty().associate { it.first.orEmpty().lowercase() to it.second.orEmpty() }
        val type = attrs["type"].orEmpty().lowercase()
        val web = html?.tag.equals("input", ignoreCase = true) && type in TEXT_TYPES
        val text = node.autofillType == View.AUTOFILL_TYPE_TEXT && (html == null || web)
        if (id != null && text && node.visibility == View.VISIBLE && node.isEnabled) {
            val kind = node.inputType and InputType.TYPE_MASK_VARIATION
            val isText = node.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT
            val isNumber = node.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_NUMBER
            out += FormField(
                index = ids.size,
                hints = node.autofillHints?.toList().orEmpty(),
                auto = attrs["autocomplete"].orEmpty(),
                names = listOfNotNull(node.idEntry, node.hint, attrs["name"], attrs["id"], attrs["label"]),
                secret = type == "password" || (isText && kind in SECRET) || (isNumber && kind == InputType.TYPE_NUMBER_VARIATION_PASSWORD),
                email = type == "email" || (isText && (kind == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || kind == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)),
                domain = domain, scheme = scheme, focused = node.isFocused,
            )
            ids += id
        }
        for (i in 0 until node.childCount) collect(node.getChildAt(i), domain, scheme, ids, out, depth + 1)
    }

    private companion object {
        const val MAX_DEPTH = 200
        const val MAX_FIELDS = 200
        val COUNT = AtomicInteger()
        val TEXT_TYPES = setOf("", "text", "email", "password", "tel", "number")
        val SECRET = setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
    }
}
