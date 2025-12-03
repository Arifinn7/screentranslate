package com.gram.screentl

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.Toast

class ShotActivity : Activity() {

    private val REQUEST_CODE_CAPTURE = 100
    private lateinit var mediaProjectionManager: MediaProjectionManager
    private var captureMode: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 1. Ambil mode dari Intent (FULL / CROP)
        captureMode = intent.getStringExtra("CAPTURE_MODE")

        // 2. Init Manager
        mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        // 3. Minta Izin Screen Capture
        // Activity ini transparan, jadi user melihat sistem dialog di atas aplikasi terakhir
        startActivityForResult(mediaProjectionManager.createScreenCaptureIntent(), REQUEST_CODE_CAPTURE)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == REQUEST_CODE_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                // Izin Diberikan! Kirim data ke Service
                OverlayService.startCaptureFromActivity(resultCode, data)
            } else {
                Toast.makeText(this, "Izin ditolak", Toast.LENGTH_SHORT).show()
                // Pastikan service kembali ke state aman jika user menolak
                if (OverlayService.instance != null) {
                    Toast.makeText(this, "Gagal mengambil gambar.", Toast.LENGTH_LONG).show()
                }
            }
            // Matikan Activity hantu ini segera
            finish()
        }
    }
}