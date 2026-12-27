package app.hida.vault.calculator

/**
 * Digits as Google Calculator shows them: the whole part of each number in groups of three
 * ("2,024+1", "34,146"). Only for showing: the formula, the engine, what is copied and what is
 * spoken keep the plain digits. Digits after a decimal point and an exponent's digits are left
 * alone, and so is a result that is scrolled or cut ("…").
 */
internal fun groupDigits(text: String): String {
    if (text.length < 4 || '…' in text) return text
    val out = StringBuilder(text.length + text.length / 3)
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c !in '0'..'9') {
            out.append(c)
            i++
            continue
        }
        var end = i
        while (end < text.length && text[end] in '0'..'9') end++
        val fraction = i > 0 && text[i - 1] == '.'
        val exponent = i > 0 && (text[i - 1] == 'E' || (i > 1 && text[i - 2] == 'E' && (text[i - 1] == '−' || text[i - 1] == '-')))
        val run = end - i
        if (fraction || exponent || run < 4) {
            out.append(text, i, end)
        } else {
            for (k in 0 until run) {
                if (k > 0 && (run - k) % 3 == 0) out.append(',')
                out.append(text[i + k])
            }
        }
        i = end
    }
    return out.toString()
}
