package io.viewer360.desktop

/** The command line and desktop app share the catalog cache, package validation and library. */
object DownloadModels {
    @JvmStatic
    fun main(args: Array<String>) {
        if (args.isEmpty() || "--help" in args) {
            println("Usage: download-models.sh --list | --refresh | ID [ID ...]")
            return
        }
        download(Ivicar(), args.toList())
    }

    internal fun download(service: Ivicar, args: List<String>) {
        val list = args == listOf("--list")
        val refresh = args == listOf("--refresh")
        require(list || refresh || args.isNotEmpty() && args.all { it.matches(Regex("[0-9]{1,18}")) }) {
            "Pass numeric catalog IDs or --list or --refresh."
        }
        val index = if (refresh || !service.cached) {
            System.err.println("Loading the public catalog…")
            service.refresh { done, total ->
                if (done > 0 && (done == total || done % 10 == 0)) System.err.println("$done / $total")
            }
        } else service.localIndex()
        if (list || refresh) {
            for (offer in index.offers) println("${offer.id}\t${offer.name}")
            return
        }
        val offers = index.offers.associateBy { it.id }
        val selected = args.distinct().map { id ->
            requireNotNull(offers[id]) { "Unknown model ID $id. Run --refresh to update the catalog." }
        }
        for (offer in selected) {
            service.load(offer)
            println(service.archive(offer.id).absolutePath)
        }
    }
}
