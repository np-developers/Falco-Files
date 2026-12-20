package com.fm.files;

/** the bottom navigation of the home screen: the floating capsule or the classic bar (Settings > Navigation style) */
interface NavBar {
    void setup(String[] names, int[] icons, CapsuleNav.Listener l);
    /** pager scroll: tab[position] fades out as tab[position+1] fades in */
    void setProgress(int position, float offset);
    /** tab 'from' fades out while tab 'to' fades in (p 0..1) */
    void setFractions(int from, int to, float p);
    /** a tap chose this tab: bars that animate on their own (classic) switch at once instead of following the page slide */
    default void select(int idx) { }
}
