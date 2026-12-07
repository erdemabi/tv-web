# TV Web

Android TV (Mi Box) için kumandayla kullanılan tek sayfa tarayıcı. Açılışta kaydettiğin adrese girer.

## Kumanda

| Tuş | Ne yapar |
|---|---|
| Yön tuşları | Sayfadaki link/menü/butonlar arasında sarı çerçeveyle gezinir; gidilecek öğe yoksa sayfayı kaydırır |
| OK | Seçili öğeye tıklar. Gömülü oynatıcı (iframe) seçiliyse imleç moduna geçer |
| Geri | Önceki sayfa. Ana sayfadayken menüyü açar |
| Geri (basılı tut) | Menü: Ana sayfa, Yenile, Adresi değiştir, İmleç modu, Masaüstü/Mobil görünüm, Çıkış |
| Tam ekran videoda sol/sağ | 10 sn geri/ileri, OK = durdur/oynat |

**İmleç modu:** Ekranda sarı bir imleç çıkar, yön tuşlarıyla gezdirip OK ile tıklarsın. Gömülü video oynatıcıları gibi yön tuşlarının ulaşamadığı yerler için. Geri tuşu kapatır.

## Derleme

`main` dalına her push'ta GitHub Actions APK'yı derler ve `latest` release'ine `TVWeb.apk` olarak koyar:

```
https://github.com/<kullanıcı>/<repo>/releases/download/latest/TVWeb.apk
```

Mi Box'ta Downloader uygulamasına bu adresi yazıp kur.
