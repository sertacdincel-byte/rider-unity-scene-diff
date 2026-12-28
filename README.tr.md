<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="src/plugin/resources/META-INF/pluginIcon_dark.svg">
  <img src="src/plugin/resources/META-INF/pluginIcon.svg" width="96" height="96" alt="Unity Scene Diff ikonu">
</picture>

# Unity Scene Diff

**Unity sahne ve prefab diff'lerini YAML olarak değil, obje ve alan olarak oku.**

[![Son sürüm](https://img.shields.io/github/v/release/sertacdincel-byte/rider-unity-scene-diff?label=s%C3%BCr%C3%BCm&color=3574F0)](https://github.com/sertacdincel-byte/rider-unity-scene-diff/releases/latest) ![Rider 2026.3+](https://img.shields.io/badge/Rider-2026.3%2B-6C707E)

<a href="README.md">English</a> · <b>Türkçe</b>

[Kurulum](#kurulum) · [Kullanım](#kullanım) · [Sorun giderme](#sorun-giderme) · [Değişiklikler](CHANGELOG.md)

</div>

<div align="center">
  <img src="docs/images/hierarchy.png" width="860" alt="Örnek bir sahnenin diff'i: solda değişen objeler, sağda önceki ve sonraki değerler">
  <br>
  <sub>Örnek bir sahnenin diff'i: solda değişen objeler, sağda önceki ve sonraki değerler</sub>
</div>

## Ne işe yarar

Bir Unity sahnesindeki küçük bir düzenleme yüzlerce YAML satırını değiştirebilir. Bu eklenti Rider'ın diff penceresine, hangi objelerin, component'lerin ve Inspector alanlarının değiştiğini guid yerine gerçek asset adlarıyla gösteren bir görüntüleyici ekler.

Her şey bilgisayarında çalışır. Arayüzü Türkçedir.

## Özellikler

| Özellik | Ne sağlar |
|---|---|
| **Hiyerarşiye göre** | Değişen objeler ağaçtaki yerlerinde, yanında Inspector'a benzeyen Önce / Sonra paneli |
| **Değişikliğe göre** | Birçok objedeki aynı değişiklik tek satırdır; örneğin bütün lambalarda "Intensity 1 → 2.5" |
| **Gerçek isimler** | Asset, script ve prefab değerleri her tarafın kendi commit'inden okunur |
| **Script değişiklikleri** | Script'ten silinen alanlar üstü çizili, adı değişenler eski adıyla görünür |
| **Daha az gürültü** | Hassasiyet farkı gibi önemsiz farklar gizlenir ama sayılır |
| **Metin ve binary sahneler** | İki biçim de Unity gerekmeden okunur |
| **Hiçbir şey sessizce atlanmaz** | Yorumlanamayan satırlar olduğu gibi listelenir |

## Gereksinimler

| Ne | Sürüm ya da ayrıntı |
|---|---|
| **Rider** | 2026.3 (build 263) veya üstü |
| **Unity projesi** | Metin ya da binary kaydedilmiş sahneler (Force Text, Mixed ya da Force Binary) |
| **Git** | Proje Git'teyse PATH'te `git` |

## Kurulum

### Önerilen: eklenti deposundan

Bir kez kur, güncellemeler Rider üzerinden kendiliğinden gelsin.

1. Rider'da **Settings → Plugins** ekranını aç, üstteki **⚙** simgesine tıkla ve **Manage Plugin Repositories…** seç.
2. **+** düğmesine bas, şu adresi yapıştır ve **OK** de:

   ```
   https://github.com/sertacdincel-byte/rider-unity-scene-diff/releases/latest/download/updatePlugins.xml
   ```

3. **Marketplace** sekmesinde **Unity Scene Diff** ara ve **Install**'a bas.
4. Rider'ı yeniden başlat.

**1.2.0'dan eski bir sürüm mü kurulu?** 1.2.0 yeni bir eklenti kimliği taşıdığı için Rider onu kendiliğinden güncellemez. Yukarıdaki adımları bir kez uygula, yeni sürüm eskisinin yerine geçer.

**Çalışıyor mu?** Bir `.unity` ya da `.prefab` dosyasının diff'ini aç ve diff penceresindeki görüntüleyici listesinden **Unity scene**'i seç.

<details>
<summary><b>Zip dosyasından kurulum</b></summary>

<br>

1. [Son sürümden](https://github.com/sertacdincel-byte/rider-unity-scene-diff/releases/latest) `UnitySceneDiff-<sürüm>.zip` dosyasını indir. Zip'i açma.
2. **Settings → Plugins → ⚙ → Install Plugin from Disk…** seç ve zip'i göster.
3. Rider'ı yeniden başlat.

Bu yolla güncellemeler kendiliğinden gelmez.

</details>

<details>
<summary><b>Kaldırma</b></summary>

<br>

**Settings → Plugins → Installed → Unity Scene Diff → Uninstall**, ardından Rider'ı yeniden başlat.

</details>

## Kullanım

<div align="center"><img src="docs/images/changes.png" width="720" alt="Aynı sahne, değişikliğe göre gruplanmış"></div>

1. Git log, Local Changes, pull request ya da **Compare with Branch** üzerinden bir sahne veya prefab diff'i aç.
2. Görüntüleyici listesinden **Unity scene**'i seç. Metin görüntüleyicisi de yerinde kalır.
3. **Değişikliğe göre** ve **Hiyerarşiye göre** arasında geç.
4. Değişikliğe göre görünümde bir satırın obje sayısına tıklayınca o objeler hiyerarşide seçilir.
5. Bağlamı görmek için **Değişmeyen alanlar**'ı, gizlenenleri görmek için **Önemsiz farklar**'ı aç.
6. Bir satıra çift tıklayınca metin diff'indeki satırına gidilir.

## Bilmekte fayda var

- **Modeller (FBX):** İçlerindeki değerler ve obje adları okunamaz; yalnızca sahnedeki override'lar gösterilir.
- **Binary sahneler:** Unity 5 ve sonrasının Editor'de kaydettiği dosyalar okunur. Oyun build'inden çıkanlar okunamaz, çünkü içlerinde alan adları yoktur. Git'in ya da bir editörün metin sanıp bozduğu binary sahne kalıcı olarak bozuktur.
- **Git dışında,** örneğin Unity Version Control'de (Plastic), adlar projenin diskteki şu anki halinden gelir: adı değişen asset yeni adıyla, silinen asset guid'iyle görünür. Eski sürümler için prefab değerleri ve script alanları tahmin edilmez.
- **Git LFS** dosyaları indirilmiş olmalıdır (`git lfs pull`).
- **İlk diff daha uzun sürebilir,** çünkü asset adlarının listesi bütün Git geçmişinden, Git yoksa `.meta` dosyalarından çıkarılır.
- Script varsayılanları yalnızca basit sabitlerse karşılaştırılır.
- Paketlerdeki asset'lerin adları için Unity projesi Git deposunun kökünde olmalıdır.
- Binary bir sahnenin metin görünümü 40 milyon karakterle sınırlıdır; sahne görünümünde sınır yoktur.

## Sorun giderme

| Belirti | Çözüm |
|---|---|
| Çok büyük bir sahnede hiçbir görünüm açılmıyor | Rider, Git'ten 20 MB'tan büyük sürümleri yüklemez. **Help → Edit Custom Properties** ile açılan dosyaya `idea.max.vcs.loaded.size.kb=204800` (200 MB) ekle ve yeniden başlat. |
| Metin diff'i açılıyor | Diff penceresindeki görüntüleyici listesinden **Unity scene**'i seç. |
| Asset'ler guid olarak görünüyor | Asset o tarafta bilinmiyor. PATH'te `git` olduğunu ve projenin deponun kökünde olduğunu kontrol et. |
| *Unity Scene Diff* Marketplace sekmesinde çıkmıyor | **Manage Plugin Repositories…** altındaki adresi ve bilgisayarının github.com'a erişebildiğini kontrol et. |

Çözülmedi mi? **Help → Show Log in Explorer** ile `idea.log`'u aç, `unitydiff` ara ve [bir issue aç](https://github.com/sertacdincel-byte/rider-unity-scene-diff/issues).

## Geliştirme

Derleme, sürüm çıkarma ve kodun nasıl çalıştığı: [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) (İngilizce). Sürümlerdeki değişiklikler: [CHANGELOG.md](CHANGELOG.md) (İngilizce).
