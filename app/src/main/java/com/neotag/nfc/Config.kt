package com.neotag.nfc

object Config {
    /**
     * Repo GitHub dùng cho tính năng CẬP NHẬT.
     * App sẽ đọc https://api.github.com/repos/<UPDATE_REPO>/releases/latest
     * và so sánh VCODE trong release note với versionCode đang cài.
     */
    const val UPDATE_REPO = "mkt44plus-bit/NeoTag"
}
