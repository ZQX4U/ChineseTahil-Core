// ChineseTahil Core
// Copyright (c) 2026 The ChineseTahil developers
// Distributed under the MIT software license, see the accompanying
// file LICENSE or https://opensource.org/licenses/MIT.

import com.chinesetahil.wallet.*;
import java.util.*;
import java.util.regex.*;

// Kamus tiga bahasa: semua kunci lengkap, penanda argumen sama di
// ketiga bahasa, ganti bahasa bekerja, kode rusak jatuh ke Indonesia.
public class TestI18n {
    static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
    static List<String> placeholders(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("%\\d+\\$s").matcher(s);
        while (m.find()) out.add(m.group());
        Collections.sort(out);
        return out;
    }
    public static void main(String[] a) {
        check(I18n.keys().size() >= 200, "kamus terlalu kecil: " + I18n.keys().size());
        for (String key : I18n.keys()) {
            String[] e = I18n.entry(key);
            check(e != null && e.length == 3, "entri rusak " + key);
            for (int i = 0; i < 3; i++)
                check(e[i] != null && !e[i].trim().isEmpty(),
                      "terjemahan kosong " + key + " bahasa " + i);
            check(placeholders(e[0]).equals(placeholders(e[1]))
                  && placeholders(e[0]).equals(placeholders(e[2])),
                  "penanda argumen beda " + key);
        }
        // Label utama benar-benar berganti bahasa.
        I18n.setLang(I18n.ID);
        check(I18n.t("send").equals("Kirim") && I18n.t("security").equals("Keamanan")
              && I18n.t("language").equals("Bahasa"), "label Indonesia");
        check(I18n.t("account_n", 2).equals("Akun 2"), "format Indonesia");
        I18n.setLang(I18n.EN);
        check(I18n.t("send").equals("Send") && I18n.t("security").equals("Security")
              && I18n.t("language").equals("Language"), "label English");
        check(I18n.t("account_n", 2).equals("Account 2"), "format English");
        check(I18n.t("confirm_send_msg", "1.500", "0.001", "1.501", "CTabc").contains("CTabc"),
              "argumen English");
        I18n.setLang(I18n.ZH);
        check(I18n.t("send").equals("发送") && I18n.t("security").equals("安全")
              && I18n.t("language").equals("语言"), "label Mandarin");
        check(I18n.t("account_n", 2).equals("账户 2"), "format Mandarin");
        // Nama bahasa selalu dalam bahasanya sendiri.
        check(I18n.nativeName(I18n.ID).equals("Bahasa Indonesia"), "nama id");
        check(I18n.nativeName(I18n.EN).equals("English"), "nama en");
        check(I18n.nativeName(I18n.ZH).equals("简体中文"), "nama zh");
        // Kode rusak/kosong tidak membuat antarmuka kosong.
        I18n.setLang("xx");
        check(I18n.getLang().equals(I18n.ID) && I18n.t("send").equals("Kirim"),
              "kode rusak jatuh ke Indonesia");
        I18n.setLang(null);
        check(I18n.getLang().equals(I18n.ID), "null jatuh ke Indonesia");
        check(I18n.PREF_KEY.equals("app_language"), "kunci SharedPreferences");
        // Pesan dari kelas murni ikut bahasa aktif.
        I18n.setLang(I18n.EN);
        check(Vault.passwordError("short", "short").contains("at least"),
              "pesan kata sandi English");
        check(new Contacts().add("", "CTabc").contains("contact name"),
              "pesan kontak English");
        I18n.setLang(I18n.ZH);
        check(Vault.strengthLabel("kuda baterai stapel benar 2026").equals("强")
              || Vault.strengthLabel("kuda baterai stapel benar 2026").equals("中"),
              "label kekuatan Mandarin");
        I18n.setLang(I18n.ID);
        System.out.println("I18N OK (" + I18n.keys().size() + " kunci x 3 bahasa)");
    }
}
