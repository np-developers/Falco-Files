package com.fm.files;

/** the filled twin of a navigation icon (shown while its page is open); icons without a twin (Recent) keep the same drawable */
final class NavIcons {
    private NavIcons() { }
    static int filled(int icon) {
        if (icon == R.drawable.ic_folder) return R.drawable.ic_folder_fill;
        if (icon == R.drawable.ic_tag) return R.drawable.ic_tag_fill;
        return icon;
    }
}
