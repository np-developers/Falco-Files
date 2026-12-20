package com.fm.files;

import java.io.File;

public class HomeItem {
    public static final int STORAGE = 0, HEADER = 1, CARD = 2;
    public int type, icon, group, progress;
    public String id, title, subtitle = "", extra = "", big = "";
    public boolean primary;
    public int othersCount;          // storage card: how many other storages (memory card, USB ...) are mounted
    public String othersNames = "";  // their names, comma separated (second page of the card)
    public File path;

    static HomeItem header(String id, String t) {
        HomeItem i = new HomeItem(); i.type = HEADER; i.id = id; i.title = t; i.group = -1; return i;
    }
    static HomeItem card(String id, String t, int icon, int group) {
        HomeItem i = new HomeItem(); i.type = CARD; i.id = id; i.title = t; i.icon = icon; i.group = group; return i;
    }
}
