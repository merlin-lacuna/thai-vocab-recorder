package app.thaivocab.practice

import android.app.Application
import app.thaivocab.core.AppProfile

class PracticeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppProfile.source = "practice_app"
        AppProfile.releaseApk = "thai-vocab-practice.apk"
        AppProfile.releaseVersionFile = "version-practice.json"
    }
}
