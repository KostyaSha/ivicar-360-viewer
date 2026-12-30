package io.viewer360.desktop

// The parser, renderer and calibration tool report their diagnostics in English.
// Translate only known messages. Preserve file paths, names and third-party details.
internal fun Language.diagnostic(message: String): String {
    if (this == Language.EN) return message
    return when (message) {
        Language.EN.calibrationFailed -> calibrationFailed
        "Calibration requires the local IVICAR v2 module." -> "Для пересчёта требуется локальный модуль IVICAR v2."
        "Calibration timed out." -> "Истекло время расчёта калибровки."
        "Check the target points." -> "Проверьте разметку."
        "The profile does not match the selected points." -> "Получен профиль для другой разметки."
        "The model contains an invalid file name." -> "Недопустимое имя файла в модели"
        "Export requires the original BIN." -> "Для экспорта нужен исходный BIN"
        "Could not verify the hinge and geometry in the exported BIN." -> "Не удалось проверить ось и геометрию экспортированного BIN"
        "The library has no local BIN files." -> "В библиотеке нет локальных BIN"
        "Invalid IVICAR ID" -> "Некорректный ID IVICAR"
        "The IVICAR catalog is empty." -> "Пустой каталог IVICAR"
        "The IVICAR file is too large." -> "Файл IVICAR слишком большой"
        "Could not load the IVICAR catalog." -> "Не удалось получить каталог IVICAR"
        "The server returned no data." -> "Сервер не вернул данные"
        "Could not load all catalog pages." -> "Не удалось прочитать все страницы каталога"
        "Invalid package size" -> "Недопустимый размер пакета"
        "Invalid package entry" -> "Недопустимый элемент в пакете"
        "Invalid file in package" -> "Недопустимый файл в пакете"
        "The package is too large." -> "Слишком большой пакет"
        "Incomplete model file" -> "Неполный файл модели"
        "The archive is missing info.json." -> "В архиве отсутствует info.json"
        "No BIN model specified in info.json." -> "В info.json не указана модель BIN"
        "The OBJ file contains no vertices." -> "OBJ не содержит вершин"
        "The OBJ file contains no polygons." -> "OBJ не содержит полигонов"
        "Invalid BIN binding order" -> "Нарушена нумерация привязок BIN"
        "The BIN exceeds the limit of 255 meshes or nodes. The original model is unchanged." -> "Превышен лимит BIN в 255 мешей или узлов. Исходная модель сохранена."
        "Could not initialize GLFW." -> "Не удалось инициализировать GLFW"
        "This GPU does not support frame readback." -> "GPU не поддерживает чтение кадра"
        "The model is empty or has invalid dimensions." -> "Пустая модель или неверные габариты"
        "Invalid 360 model file" -> "Файл не является моделью 360"
        "bgfx could not allocate a GPU resource." -> "bgfx не смог выделить ресурс GPU"
        "Could not calculate the projection. Check the target points." -> "Не удалось построить проекцию. Проверьте разметку мишеней."
        "Negative byte count" -> "Отрицательное количество байтов"
        "Node count changed between header passes" -> "Изменилось число узлов в заголовке"
        "360 material block must be 48 bytes" -> "Блок материала 360 должен занимать 48 байт"
        else -> localizedDetails(message)
    }
}

private fun localizedDetails(message: String): String {
    fun argument(prefix: String, suffix: String = "") = message.removePrefix(prefix).removeSuffix(suffix)
    return when {
        message.startsWith("Check the order of the target corners for camera ") ->
            "Камера ${argument("Check the order of the target corners for camera ")} Проверьте порядок углов мишени."
        message.startsWith("Check the target points. ") ->
            "Проверьте разметку. ${argument("Check the target points. ")}"
        message.startsWith("File ") && message.endsWith(" already exists.") ->
            "Файл ${argument("File ", " already exists.")} уже существует."
        message.startsWith("Conflicting textures named ") ->
            "Конфликт текстур ${argument("Conflicting textures named ")}"
        message.startsWith("The server returned HTTP ") -> "Сервер вернул ${argument("The server returned ")}"
        message.startsWith("The archive is missing ") -> "В архиве отсутствует ${argument("The archive is missing ")}"
        message.startsWith("Checksum mismatch for ") -> "Не совпала контрольная сумма ${argument("Checksum mismatch for ")}"
        message.startsWith("Unknown shader format for ") -> "Неизвестный формат шейдера ${argument("Unknown shader format for ")}"
        message.startsWith("No trunk lid binding for code ") -> "Нет привязки к крышке для кода ${message.substringAfterLast(' ')}"
        message.endsWith(" is unavailable.") -> "Недоступен ${message.removeSuffix(" is unavailable.")}"
        message.startsWith("Invalid indices in mesh ") -> "Неверные индексы в меше ${message.substringAfterLast(' ')}"
        message.startsWith("Invalid coordinates in mesh ") -> "Неверные координаты в меше ${message.substringAfterLast(' ')}"
        message.startsWith("Missing binding for mesh ") -> "Нет привязки меша ${message.substringAfterLast(' ')}"
        message.startsWith("Missing material for mesh ") -> "Нет материала меша ${message.substringAfterLast(' ')}"
        message.startsWith("360 BIN truncated at ") -> "Файл 360 BIN обрывается на ${message.substringAfterLast(' ')}"
        message.startsWith("360 BIN has ") && message.contains(" trailing bytes at ") ->
            "Лишних байтов в 360 BIN ${argument("360 BIN has ").substringBefore(' ')} по смещению ${message.substringAfterLast(' ')}"
        else -> message
    }
}
