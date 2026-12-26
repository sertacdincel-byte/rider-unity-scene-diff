# Unity Scene Diff

[English](README.md)

Unity `.unity` ve `.prefab` dosyalarının git diff'ini okunur hale getiren Rider eklentisi. YAML satırları yerine hangi objenin, component'in ve Inspector alanının değiştiğini gösterir. Arayüzü Türkçedir.

- **Bir sahne ya da prefab diff'i açın** (Git log, Local Changes, pull request, Compare with Branch) ve diff penceresindeki görüntüleyici listesinden **Unity scene**'i seçin. Metin görüntüleyicisi de yerinde kalır.
- **Değişikliğe göre:** Birçok objedeki aynı değişiklik tek satırdır, örneğin "Intensity 10 → 1, 16 obje". Sayıya tıklayınca o objeler hiyerarşide seçilir.
- **Hiyerarşiye göre:** Değişen objeler ağaçtaki yerlerinde, yanında Inspector'a benzeyen Önce / Sonra paneli.
- **Gerçek isimler:** Asset, script ve prefab değerleri her tarafın kendi commit'inden okunur. Referanslarda guid yerine asset adı görünür.
- **Script'ten silinen alanlar** kırmızı ve üstü çizili, adı değişen alanlar eski adıyla birlikte gösterilir.
- **Değişmeyen alanlar** düğmesi, değişen component'lerin diğer alanlarını da ekler. Prefab instance'larda da çalışır.
- **Önemsiz farklar** (hassasiyet farkı, prefab ile aynı olan override gibi) gizlenir ama sayılır.
- **Hiçbir şey sessizce atlanmaz:** Yorumlanamayan satırlar olduğu gibi listelenir.

Her şey bilgisayarınızda çalışır.

## Kurulum

Rider 2026.3 (build 263) veya üstü ve bir Unity projesi gerekir. Proje git'teyse PATH'te `git` de olmalıdır. Sahneler metin ya da binary kaydedilmiş olabilir.

### Eklenti deposundan (önerilen)

Güncellemeler IDE üzerinden kendiliğinden gelir.

1. Rider → **Settings → Plugins → ⚙ → Manage Plugin Repositories… → +**, şu adresi ekleyin:
   ```
   https://github.com/sertacdincel-byte/rider-unity-scene-diff/releases/latest/download/updatePlugins.xml
   ```
2. **Marketplace** sekmesinde *Unity Scene Diff*'i arayın → **Install** → Rider'ı yeniden başlatın.

### Diskten

1. [Releases](https://github.com/sertacdincel-byte/rider-unity-scene-diff/releases) sayfasından `UnitySceneDiff-<sürüm>.zip` dosyasını indirin. Zip'i açmayın.
2. **Settings → Plugins → ⚙ → Install Plugin from Disk…** → zip'i seçin → yeniden başlatın.

Bu yolla kurulunca güncellemeler kendiliğinden gelmez.

## Sınırlar

- FBX gibi model dosyalarının içindeki değerler ve obje adları okunamaz. Modellerde yalnızca sahnedeki override'lar bilinir.
- Binary sahnelerde Unity 5 ve sonrasının Editor'de kaydettiği dosyalar okunur, projenin Unity sürümü fark etmez. Oyun build'inden çıkan dosyalar okunamaz, çünkü içlerinde alan adları yoktur. Git'in ya da bir editörün metin sanıp bozduğu binary sahneler de okunamaz.
- Git dışında, örneğin Unity Version Control'de (Plastic), asset, script ve prefab adları projenin diskteki şu anki halinden okunur: adı değişen asset yeni adıyla, silinen asset guid'iyle görünür. Eski sürümler için prefab değerleri ve script alanları tahmin edilmez.
- Rider git'ten 20 MB'tan büyük sürümleri yüklemez, bu yüzden onlarda hiçbir görünüm açılmaz. Sınırı yükseltmek için **Help → Edit Custom Properties** ile açılan dosyaya `idea.max.vcs.loaded.size.kb=204800` (200 MB) ekleyip Rider'ı yeniden başlatın.
- Git LFS'teki dosyalar indirilmiş olmalıdır (`git lfs pull`).
- Binary bir sahnenin metin görünümü 40 milyon karakterle sınırlıdır. Sahne görünümünde sınır yoktur.
- Asset isimlerinin listesi ilk kullanımda bütün git geçmişinden, git yoksa projedeki `.meta` dosyalarından çıkarılır, bu yüzden ilk açılış daha uzun sürebilir.
- Paketlerdeki asset'lerin adları için Unity projesi git deposunun kökünde olmalıdır.

## Derleme

```powershell
./build.ps1                                     # testleri çalıştırır, build/distributions/UnitySceneDiff-<sürüm>.zip üretir
./build.ps1 -History C:\yol\UnityProjesi        # projenin bütün git geçmişini de karşılaştırır
./release.ps1                                   # zip ve updatePlugins.xml ile GitHub release'i
```

Derleme Rider'ın kendi JBR'ıyla yapılır, Gradle gerekmez. Kodun nasıl çalıştığı [İngilizce README](README.md#how-it-works) içinde anlatılıyor.
