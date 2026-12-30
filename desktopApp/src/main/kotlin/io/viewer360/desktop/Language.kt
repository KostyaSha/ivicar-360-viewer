package io.viewer360.desktop

import androidx.compose.runtime.compositionLocalOf
import java.io.File
import java.io.IOException
import java.util.Locale

internal val LocalLanguage = compositionLocalOf { Language.EN }

// Keep the arguments of asynchronous notifications until the UI chooses the language.
internal typealias UiMessage = (Language) -> String

internal enum class Language(val code: String, val nativeName: String) {
    EN("en", "English"), RU("ru", "Русский");

    val locale: Locale = Locale.forLanguageTag(code)
    private fun text(en: String, ru: String) = if (code == "ru") ru else en

    companion object {
        fun read(file: File): Language {
            val code = try { file.readText().trim() } catch (_: IOException) { return EN }
            return entries.firstOrNull { it.code == code } ?: EN
        }
    }

    fun save(file: File) = file.replaceWith(code.encodeToByteArray())

    // Panels and workspace
    val frontLeft = text("Front left", "Передняя левая")
    val frontRight = text("Front right", "Передняя правая")
    val rearLeft = text("Rear left", "Задняя левая")
    val rearRight = text("Rear right", "Задняя правая")
    val hood = text("Hood", "Капот")
    val trunk = text("Trunk", "Багажник")
    val ready = text("Ready", "Готово")
    val browse = text("Browse catalog", "Перейти в каталог")
    val noLocal = text("Add a folder to list local models.", "Добавьте папку с моделями.")
    val emptyHint = text("Use Open file… or select a model from the catalog.",
        "Нажмите «Открыть файл…» или выберите модель в каталоге.")
    val catalogPrompt = text("Click Refresh to load the public catalog.",
        "Нажмите «Обновить», чтобы загрузить публичный каталог.")
    val cameraAssetsHint = text("For 360° view, configure the local camera pack using VIEWER360_ASSETS and restart.",
        "Для обзора 360° укажите папку с файлами камер в VIEWER360_ASSETS и перезапустите приложение.")
    val starting = text("Starting bgfx…", "Запуск bgfx…")
    val chooseModelFolder = text("Select a 360 model folder", "Папка с моделями 360")
    val selectFolder = text("Select folder", "Выбрать папку")
    val emptyFolder = text("No BIN or OBJ models found in this folder.", "В папке нет моделей BIN или OBJ")
    val surround = text("360° view", "Камеры 360°")
    val calibration = text("Calibration", "Калибровка")
    val autoBalance = text("Auto balance", "Автобаланс")
    val logo = text("Logo", "Логотип")
    val languageSaveError = text(
        "Could not save your language preference.",
        "Не удалось сохранить выбранный язык.")
    val openFile = text("Open file…", "Открыть файл…")
    val openModel = text("Open a BIN, OBJ or TAR.GZ model", "Модель BIN, OBJ или архив TAR.GZ")
    val close = text("Close", "Закрыть")
    val fourCameras = text("4 cameras", "4 камеры")
    val openPrompt = text("Open a BIN, OBJ or TAR.GZ model", "Откройте BIN, OBJ или архив TAR.GZ")
    val parts = text("Parts", "Детали")
    val models = text("Models", "Модели")
    val catalog = text("Catalog", "Каталог")
    val meshes = text("Meshes", "Мешей")
    val vertices = text("Vertices", "Вершин")
    val triangles = text("Triangles", "Треугольников")
    fun loading(name: String) = text("Loading $name…", "Загрузка $name…")
    val componentCode = text("code", "код")

    // Model library and controls
    val seams8296 = text("8296 seams", "Швы 8296")
    val seams360 = text("360 seams", "Швы 360")
    val leftSeams = text("Left seams · front / rear", "Левые швы · спереди / сзади")
    val frames8296 = text("8296 frames", "Кадры 8296")
    val searchFiles = text("Model, file name or path", "Модель, имя файла или путь")
    val noModels = text("No matching models", "Нет подходящих моделей")
    val active = text("Active", "Открыта")
    val materials = text("Materials", "Материалов")
    val addFolder = text("Add folder…", "Добавить папку…")
    val bodyPanels = text("Body panels", "Детали кузова")
    val reset = text("Reset", "Сбросить")
    val engineBay = text("Engine bay", "Моторный отсек")
    val closeDoors = text("Close doors", "Закрыть двери")
    val openDoors = text("Open doors", "Открыть двери")
    val closeAll = text("Close all", "Закрыть всё")
    val sliding = text("sliding", "сдвиг")
    val trunkHinge = text("Trunk hinge", "Крепления багажника")
    val fromGeometry = text("From geometry", "По геометрии")
    val matchApk = text("Match APK", "Как в APK")
    val estimatedHinge = text(
        "The lid geometry determines the hinge and seams.",
        "Ось и швы рассчитаны по форме крышки.")
    val inactiveHinge = text(
        "The BIN has no active V axis. The trunk stays closed.",
        "В BIN нет активной оси V. Багажник неподвижен.")
    val noTrunk = text("No separate trunk lid.", "Нет отдельной крышки багажника.")
    val binHinge = text(
        "The BIN defines the trunk’s V axis and bindings.",
        "Ось V и привязки багажника заданы в BIN.")
    val lights = text("Lights", "Свет")
    val headlights = text("Headlights", "Фары")
    val brakeLights = text("Brake lights", "Стоп-сигналы")
    val left = text("← Left", "← Левый")
    val hazards = text("Hazards", "Аварийка")
    val right = text("Right →", "Правый →")
    val wheels = text("Wheels", "Колёса")
    val steeringAngle = text("Steering angle", "Угол поворота")
    val rotation = text("Wheel rotation", "Вращение")
    val partsAndMaterials = text("Parts and materials", "Узлы и материалы")
    val frontLeftWheel = text("Front left wheel", "Переднее левое колесо")
    val frontRightWheel = text("Front right wheel", "Переднее правое колесо")
    val rearLeftWheel = text("Rear left wheel", "Заднее левое колесо")
    val rearRightWheel = text("Rear right wheel", "Заднее правое колесо")
    val body = text("Body", "Кузов")

    // View and paint
    val mouseHint = text(
        "Drag to rotate  ·  Scroll to zoom",
        "Тяните для поворота  ·  Колесо мыши для масштаба")
    val front = text("Front", "Спереди")
    val side = text("Side", "Сбоку")
    val rear = text("Rear", "Сзади")
    val top = text("Top", "Сверху")
    val interior = text("Interior", "Салон")
    val silver = text("Silver", "Серебро")
    val graphite = text("Graphite", "Графит")
    val blue = text("Blue", "Синий")
    val red = text("Red", "Красный")
    val original = text("Original", "Исходный")
    val overview = text("Overview", "Общий вид")
    val steeringWheel = text("Steering wheel", "Руль")
    val instruments = text("Instruments", "Приборы")
    val console = text("Center console", "Консоль")
    val infotainment = text("Infotainment", "Магнитола")

    // Camera calibration
    val frontCamera = text("Front camera", "Передняя")
    val rearCamera = text("Rear camera", "Задняя")
    val leftCamera = text("Left camera", "Левая")
    val rightCamera = text("Right camera", "Правая")
    val calibrationFailed = text("Calibration failed.", "Не удалось выполнить калибровку")
    val calibrate360 = text("360° calibration", "Калибровка 360°")
    val cancel = text("Cancel", "Отмена")
    val pattern1 = text("Pattern 1", "Шаблон 1")
    val moveTargets = text(
        "Drag the points to the corners of the two black squares. Use the arrows for fine adjustments.",
        "Перетащите точки на углы двух чёрных квадратов. Для точной подстройки используйте стрелки.")
    val activeProfile = text("Active profile", "Действующий профиль")
    val opticalCenter = text("Optical center", "Оптический центр")
    val estimatedError = text("Estimated error", "Оценка ошибки")
    val restoreDefaults = text("Restore defaults", "Исходный профиль")
    val calibrating = text(
        "Calibrating all four cameras with IVICAR v2…",
        "Расчёт четырёх камер в IVICAR v2…")
    val missingSolver = text(
        "Calibration requires a configured local solver.",
        "Для калибровки подключите локальный модуль расчёта.")
    val calibrationHint = text(
        "This profile applies to all models. Auto calibration detects the points again.",
        "Профиль сохранится для всех моделей. Автокалибровка заново найдёт точки.")
    val autoCalibration = text("Auto calibration", "Автокалибровка")
    val applyPoints = text("Apply points", "Применить точки")
    fun point(number: Int) = text("Point $number of 8", "Точка $number из 8")

    // Export and reports
    val noLid = text(
        "Could not identify a separate trunk lid (code 16).",
        "Не удалось выделить отдельную панель багажника (код 16).")
    val source = text("Source", "Источник")
    val status = text("Status", "Статус")
    val meshesSplit = text("Meshes split", "Разделено мешей")
    val partsAttached = text("Parts attached", "Привязано деталей")
    val note = text("Note", "Примечание")
    val error = text("Error", "Ошибка")
    val skipped = text("Skipped", "Пропуск")
    val newAxis = text("New axis", "Новая ось")
    val originalAxis = text("Original axis", "Исходная ось")
    val missingTextures = text("Missing textures", "Нет текстур")
    val archive = text("Archive", "Архив")
    val withoutLogo = text("Without logo", "Без логотипа")
    val withLogo = text("With logo", "С логотипом")
    val exportFolder = text("Choose a folder for the corrected models", "Папка для исправленных моделей")
    val saveHere = text("Save here", "Сохранить сюда")
    val exportBin = text("Export BIN", "Экспорт BIN")
    val exportAction = "$exportBin…"
    val checkingModel = text("Checking model…", "Проверка модели…")
    val exportFailed = text("Export failed", "Ошибка экспорта")
    val binSaved = text("BIN saved", "BIN сохранён")
    val exportStopped = text("Export stopped", "Экспорт остановлен")
    val librarySaved = text("Library saved", "Библиотека сохранена")
    val finishingArchive = text("Finishing the current archive…", "Завершаю текущий архив…")
    val verifiedAxis = text("Calculated and verified the V axis.", "Ось V рассчитана и проверена.")
    val keptAxis = text("Kept the original V axis.", "Сохранена исходная ось V.")
    val reportHint = text(
        "See report.tsv for details about each file.",
        "Подробности по каждому файлу в report.tsv")
    val exportHint = text(
        "If the trunk hinge axis is missing, the viewer calculates it and splits the rear lights along the lid seam. The BIN and textures go into a new folder.",
        "360 Viewer рассчитает недостающую ось багажника и разделит фонари по шву крышки. BIN и текстуры сохранятся в новой папке.")
    val currentModel = text("Current model…", "Текущая модель…")
    val openForExport = text(
        "Open a BIN or model archive to export it.",
        "Для экспорта откройте BIN или архив модели.")
    val entireLibrary = text("Entire library…", "Вся библиотека…")
    val libraryHint = text(
        "Includes local BIN files from Models and both logo options in downloaded archives. The report lists models without a separate trunk lid.",
        "Все локальные BIN из вкладки «Модели» и скачанные архивы с обоими вариантами логотипа. Файлы без отдельной крышки попадут в отчёт.")
    val stop = text("Stop", "Остановить")
    val openBin = text("Open BIN", "Открыть BIN")
    fun sourceProgress(index: Int, total: Int) = text("Source $index of $total", "Источник $index из $total")
    fun results(saved: Int, skipped: Int, errors: Int) = text(
        "Saved $saved · Skipped $skipped · Errors $errors",
        "Сохранено $saved · Пропущено $skipped · Ошибок $errors")
    fun incomplete(count: Int) = text("BIN files with missing textures · $count", "BIN с недостающими текстурами · $count")

    // Renderer and catalog
    val bgfxError = text("bgfx error", "Ошибка bgfx")
    val renderingFailed = text("Rendering failed", "Ошибка рендера")
    val preparingModel = text("Preparing model…", "Подготовка модели…")
    val catalogFailed = text(
        "Could not load the catalog. Click Refresh to try again.",
        "Не удалось прочитать список. Нажмите «Обновить».")
    val preparing = text("Preparing…", "Подготовка…")
    val stopped = text("Stopped", "Остановлено")
    val downloadFailed = text(
        "Download failed. Check your network connection.",
        "Ошибка загрузки. Проверьте подключение к сети.")
    val catalogUpdated = text("Catalog updated", "Каталог обновлён")
    val allArchives = text("All archives downloaded", "Все архивы скачаны")
    val searchCatalog = text("Model, make or ID", "Название, марка или ID")
    val allMakes = text("All makes", "Все марки")
    val onDisk = text("On disk", "На диске")
    val download = text("Download", "Скачать")
    val refresh = text("Refresh", "Обновить")
    val allDownloaded = text("All downloaded", "Всё скачано")
    val downloadAll = text("Download all", "Скачать все")
    fun refreshing(done: Int, total: Int) = text("Refreshing · $done of $total", "Обновление · $done из $total")
    fun downloading(done: Int, total: Int) = text("Downloading · $done of $total", "Скачивание · $done из $total")
    fun failedDownloads(count: Int) = text("Failed downloads · $count", "Не удалось скачать $count")
    fun downloaded(count: Int, total: Int) = text("Downloaded $count of $total", "Скачано $count из $total")
    fun matches(count: Int) = text("Matches $count", "Найдено $count")
}
