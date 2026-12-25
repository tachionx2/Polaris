package com.tachionx.polaris.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import java.io.File
import java.util.Locale

/** Azioni di sistema: condivisione, SOS, chiamate, appunti. */
object Actions {
    fun positionText(ll: LL, alt: Double? = null): String {
        val c = String.format(Locale.US, "%.6f,%.6f", ll.lat, ll.lon)
        val where = Core.where.value
        val place = listOfNotNull(where?.road, where?.municipality, where?.province).joinToString(", ")
        return buildString {
            append(tr("📍 La mia posizione", "📍 My location"))
            if (place.isNotBlank()) append(": $place")
            append("\n$c")
            alt?.let { append(tr(" · quota ", " · altitude ") + "${it.toInt()} m") }
            append("\nhttps://maps.google.com/?q=$c")
            append("\nhttps://www.openstreetmap.org/?mlat=${ll.lat}&mlon=${ll.lon}#map=17/${ll.lat}/${ll.lon}")
            append("\n${Geo.dms(ll)}")
        }
    }

    fun shareText(ctx: Context, text: String, title: String = "Polaris") {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, title)
        ctx.startActivity(Intent.createChooser(i, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun sharePosition(ctx: Context) {
        val f = Core.location.fix.value ?: run { Core.toast(tr("Posizione GPS non disponibile", "GPS position unavailable")); return }
        shareText(ctx, positionText(f.ll, f.altitude), tr("Posizione", "Location"))
    }

    fun whatsappPosition(ctx: Context) {
        val f = Core.location.fix.value ?: return
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage("com.whatsapp").putExtra(Intent.EXTRA_TEXT, positionText(f.ll, f.altitude))
        runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { sharePosition(ctx) }
    }

    fun whatsappText(ctx: Context, text: String) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage("com.whatsapp").putExtra(Intent.EXTRA_TEXT, text)
        runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { shareText(ctx, text) }
    }

    fun shareFile(ctx: Context, file: File, mime: String) {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
        val i = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(i, file.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun dial(ctx: Context, number: String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + number.trim())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Apre Google Maps sul luogo per vedere stelle, recensioni e foto (dati di Google, non disponibili gratis dentro l'app). */
    fun openReviews(ctx: Context, name: String, ll: LL) {
        val u = Uri.parse("https://www.google.com/maps/search/${Uri.encode(name)}/@${ll.lat},${ll.lon},17z")
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun openInMaps(ctx: Context, ll: LL, label: String) {
        val u = Uri.parse("geo:${ll.lat},${ll.lon}?q=${ll.lat},${ll.lon}(${Uri.encode(label)})")
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun openLocationSettings(ctx: Context) {
        runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun openAppSettings(ctx: Context) {
        runCatching {
            ctx.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun copy(ctx: Context, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Polaris", text))
        Core.toast(tr("Copiato", "Copied"))
    }

    fun contacts(): List<String> = Core.settings.value.emergencyContacts.split(',', ';', '\n').map { it.trim() }.filter { it.length >= 5 }

    fun canSms(ctx: Context) = ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    /**
     * Messaggio SOS ai contatti di emergenza: invio diretto se il permesso SMS è concesso,
     * altrimenti apre l'app Messaggi già compilata.
     */
    fun sosMessage(ctx: Context, auto: Boolean): Boolean {
        val f = Core.location.fix.value
        val body = tr("🆘 SOS — ho bisogno di aiuto.", "🆘 SOS — I need help.") + "\n" +
            (f?.let { positionText(it.ll, it.altitude) } ?: tr("Posizione non disponibile", "Position unavailable")) +
            (if (auto) tr("\n(Inviato automaticamente da Polaris dopo un possibile incidente)", "\n(Sent automatically by Polaris after a possible crash)") else "")
        val list = contacts()
        if (list.isEmpty()) {
            if (!auto) shareText(ctx, body, "SOS")
            return false
        }
        if (canSms(ctx)) {
            val sms: SmsManager = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java)
            else @Suppress("DEPRECATION") SmsManager.getDefault()
            var ok = true
            for (n in list) runCatching { sms.sendMultipartTextMessage(n, null, sms.divideMessage(body), null, null) }.onFailure { ok = false }
            Core.toast(if (ok) tr("SOS inviato a ${list.size} contatti", "SOS sent to ${list.size} contacts") else tr("Invio SMS non riuscito", "SMS sending failed"))
            return ok
        }
        val u = Uri.parse("smsto:" + list.joinToString(";"))
        runCatching { ctx.startActivity(Intent(Intent.ACTION_SENDTO, u).putExtra("sms_body", body).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        return true
    }
}
