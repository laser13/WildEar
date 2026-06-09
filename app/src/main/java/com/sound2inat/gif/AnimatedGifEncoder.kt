package com.sound2inat.gif

import android.graphics.Bitmap
import java.io.IOException
import java.io.OutputStream

/**
 * Public-domain animated GIF encoder (Kevin Weiner, ACME-style), ported to Kotlin.
 * Writes a GIF89a stream. Per-frame NeuQuant palette + LZW compression.
 *
 * Original Java: AnimatedGifEncoder by Kevin Weiner (FM Software), released to the public domain.
 * LZWEncoder adapted from Jef Poskanzer's Acme GifEncoder; NeuQuant by Anthony Dekker.
 */
class AnimatedGifEncoder {
    private var width = 0
    private var height = 0
    private var transparent: Int? = null
    private var transIndex = 0
    private var repeat = -1
    private var delay = 0
    private var started = false
    private var out: OutputStream? = null
    private var image: Bitmap? = null
    private var pixels: ByteArray? = null
    private var indexedPixels: ByteArray? = null
    private var colorDepth = 0
    private var colorTab: ByteArray? = null
    private val usedEntry = BooleanArray(256)
    private val palSize = 7
    private var dispose = -1
    private var closeStream = false
    private var firstFrame = true
    private var sizeSet = false
    private var sample = 10

    /** Frames per second; converted to the GIF per-frame delay (centiseconds). */
    fun setFrameRate(fps: Float) {
        if (fps != 0f) {
            delay = Math.round(100f / fps)
        }
    }

    /** NeuQuant sample factor 1..30 (1 = best quality/slowest, 10 = default). */
    fun setQuality(quality: Int) {
        var q = quality
        if (q < 1) q = 1
        sample = q
    }

    private fun setSize(w: Int, h: Int) {
        if (started && !firstFrame) return
        width = w
        height = h
        if (width < 1) width = 320
        if (height < 1) height = 240
        sizeSet = true
    }

    /** 0 = loop forever; -1 = no repeat. Call before the first addFrame. */
    fun setRepeat(iterations: Int) {
        if (iterations >= 0) {
            repeat = iterations
        }
    }

    /** Adds one frame (ARGB_8888 expected). Returns false on error. */
    fun addFrame(bitmap: Bitmap): Boolean {
        if (!started) return false
        var ok = true
        try {
            if (!sizeSet) {
                setSize(bitmap.width, bitmap.height)
            }
            image = bitmap
            getImagePixels() // convert to correct format if necessary
            analyzePixels() // build color table & map pixels
            if (firstFrame) {
                writeLSD() // logical screen descriptor
                writePalette() // global color table
                if (repeat >= 0) {
                    writeNetscapeExt()
                }
            }
            writeGraphicCtrlExt() // write graphic control extension
            writeImageDesc() // image descriptor
            if (!firstFrame) {
                writePalette() // local color table
            }
            writePixels() // encode and write pixel data
            firstFrame = false
        } catch (e: IOException) {
            ok = false
        }
        return ok
    }

    /** Flushes the trailer. Returns false on error. Does NOT close [os]. */
    fun finish(): Boolean {
        if (!started) return false
        var ok = true
        started = false
        try {
            out?.write(0x3b) // gif trailer
            out?.flush()
            if (closeStream) {
                out?.close()
            }
        } catch (e: IOException) {
            ok = false
        }
        // reset for subsequent use
        transIndex = 0
        out = null
        image = null
        pixels = null
        indexedPixels = null
        colorTab = null
        closeStream = false
        firstFrame = true
        return ok
    }

    /** Start writing to [os]. Returns false on I/O error. */
    fun start(os: OutputStream): Boolean {
        var ok = true
        closeStream = false
        out = os
        try {
            writeString("GIF89a") // header
        } catch (e: IOException) {
            ok = false
        }
        started = ok
        return ok
    }

    /** Analyzes image colors and creates color map. */
    private fun analyzePixels() {
        val pix = pixels ?: return
        val len = pix.size
        val nPix = len / 3
        indexedPixels = ByteArray(nPix)
        val nq = NeuQuant(pix, len, sample)
        colorTab = nq.process() // create reduced palette
        // convert map from BGR to RGB
        val tab = colorTab!!
        var i = 0
        while (i < tab.size) {
            val temp = tab[i]
            tab[i] = tab[i + 2]
            tab[i + 2] = temp
            usedEntry[i / 3] = false
            i += 3
        }
        // map image pixels to new palette
        var k = 0
        val indexed = indexedPixels!!
        for (j in 0 until nPix) {
            val index = nq.map(
                pix[k++].toInt() and 0xff,
                pix[k++].toInt() and 0xff,
                pix[k++].toInt() and 0xff,
            )
            usedEntry[index] = true
            indexed[j] = index.toByte()
        }
        pixels = null
        colorDepth = 8
        // get closest match to transparent color if specified
        transparent?.let {
            transIndex = findClosest(it)
        }
    }

    /** Returns index of palette color closest to c. */
    private fun findClosest(c: Int): Int {
        val tab = colorTab ?: return -1
        val r = (c shr 16) and 0xff
        val g = (c shr 8) and 0xff
        val b = c and 0xff
        var minpos = 0
        var dmin = 256 * 256 * 256
        var i = 0
        while (i < tab.size) {
            val dr = r - (tab[i++].toInt() and 0xff)
            val dg = g - (tab[i++].toInt() and 0xff)
            val db = b - (tab[i++].toInt() and 0xff)
            val d = dr * dr + dg * dg + db * db
            val index = i / 3
            if (usedEntry[index] && d < dmin) {
                dmin = d
                minpos = index - 1
            }
        }
        return minpos
    }

    /** Reads pixels from the bitmap, converting ARGB ints to RGB byte triples. */
    private fun getImagePixels() {
        val img = image ?: return
        val w = img.width
        val h = img.height
        // honor the size that was set (first frame fixes it)
        val rawPixels = IntArray(w * h)
        img.getPixels(rawPixels, 0, w, 0, 0, w, h)
        val out = ByteArray(w * h * 3)
        var bytePos = 0
        for (i in rawPixels.indices) {
            val argb = rawPixels[i]
            val a = (argb shr 24) and 0xff
            // NeuQuant expects BGR byte order (learn() reads b,g,r from p[0],p[1],p[2]); the
            // palette is swapped back to RGB in analyzePixels. Writing RGB here swaps red<->blue
            // and destabilises per-frame quantization ("dancing" colours). Write B, G, R.
            // composite over black: scale RGB by alpha/255 so transparent areas become black.
            if (a == 0xff || a == 0) {
                val rgb = if (a == 0) 0 else argb
                out[bytePos++] = (rgb and 0xff).toByte() // B
                out[bytePos++] = ((rgb shr 8) and 0xff).toByte() // G
                out[bytePos++] = ((rgb shr 16) and 0xff).toByte() // R
            } else {
                val r = ((argb shr 16) and 0xff) * a / 0xff
                val g = ((argb shr 8) and 0xff) * a / 0xff
                val b = (argb and 0xff) * a / 0xff
                out[bytePos++] = b.toByte() // B
                out[bytePos++] = g.toByte() // G
                out[bytePos++] = r.toByte() // R
            }
        }
        pixels = out
    }

    /** Writes Graphic Control Extension. */
    private fun writeGraphicCtrlExt() {
        val os = out ?: return
        os.write(0x21) // extension introducer
        os.write(0xf9) // GCE label
        os.write(4) // data block size
        val transp: Int
        var disp: Int
        if (transparent == null) {
            transp = 0
            disp = 0 // dispose = no action
        } else {
            transp = 1
            disp = 2 // force clear if using transparent color
        }
        if (dispose >= 0) {
            disp = dispose and 7 // user override
        }
        disp = disp shl 2
        // packed fields
        os.write(0 or disp or 0 or transp)
        writeShort(delay) // delay x 1/100 sec
        os.write(transIndex) // transparent color index
        os.write(0) // block terminator
    }

    /** Writes Image Descriptor. */
    private fun writeImageDesc() {
        val os = out ?: return
        os.write(0x2c) // image separator
        writeShort(0) // image position x,y = 0,0
        writeShort(0)
        writeShort(width) // image size
        writeShort(height)
        // packed fields
        if (firstFrame) {
            // no LCT - GCT is used for first (or only) frame
            os.write(0)
        } else {
            // specify normal LCT
            os.write(0x80 or 0 or 0 or 0 or palSize)
        }
    }

    /** Writes Logical Screen Descriptor. */
    private fun writeLSD() {
        // logical screen size
        writeShort(width)
        writeShort(height)
        // packed fields
        out?.write(0x80 or 0x70 or 0x00 or palSize)
        out?.write(0) // background color index
        out?.write(0) // pixel aspect ratio - assume 1:1
    }

    /** Writes Netscape application extension to define repeat count. */
    private fun writeNetscapeExt() {
        val os = out ?: return
        os.write(0x21) // extension introducer
        os.write(0xff) // app extension label
        os.write(11) // block size
        writeString("NETSCAPE2.0") // app id + auth code
        os.write(3) // sub-block size
        os.write(1) // loop sub-block id
        writeShort(repeat) // loop count (extra iterations, 0=repeat forever)
        os.write(0) // block terminator
    }

    /** Writes color table. */
    private fun writePalette() {
        val os = out ?: return
        val tab = colorTab ?: return
        os.write(tab, 0, tab.size)
        val n = (3 * 256) - tab.size
        for (i in 0 until n) {
            os.write(0)
        }
    }

    /** Encodes and writes pixel data. */
    private fun writePixels() {
        val os = out ?: return
        val encoder = LZWEncoder(width, height, indexedPixels!!, colorDepth)
        encoder.encode(os)
    }

    /** Write 16-bit value to output stream, LSB first. */
    private fun writeShort(value: Int) {
        out?.write(value and 0xff)
        out?.write((value shr 8) and 0xff)
    }

    /** Writes string to output stream. */
    private fun writeString(s: String) {
        val os = out ?: return
        for (element in s) {
            os.write(element.code)
        }
    }
}

/**
 * GIF LZW encoder. Adapted to public domain from Jef Poskanzer's Acme GifEncoder
 * (which in turn derives from ppmtogif / GIFCOMPR.C by David Rowley).
 */
private class LZWEncoder(
    private val imgW: Int,
    private val imgH: Int,
    private val pixAry: ByteArray,
    colorDepth: Int,
) {
    companion object {
        private const val EOF = -1
        private const val BITS = 12
        private const val HSIZE = 5003 // 80% occupancy
    }

    private val initCodeSize: Int = Math.max(2, colorDepth)
    private var remaining = 0
    private var curPixel = 0

    // GIFCOMPR.C - GIF Image compression routine
    private var nBits = 0
    private val maxbits = BITS
    private var maxcode = 0
    private val maxmaxcode = 1 shl BITS

    private val htab = IntArray(HSIZE)
    private val codetab = IntArray(HSIZE)
    private val hsize = HSIZE

    private var freeEnt = 0
    private var clearFlg = false

    private var gInitBits = 0
    private var clearCode = 0
    private var eofCode = 0

    // output accumulator
    private var curAccum = 0
    private var curBits = 0
    private val masks = intArrayOf(
        0x0000, 0x0001, 0x0003, 0x0007, 0x000F, 0x001F, 0x003F, 0x007F,
        0x00FF, 0x01FF, 0x03FF, 0x07FF, 0x0FFF, 0x1FFF, 0x3FFF, 0x7FFF, 0xFFFF,
    )

    // packet of bytes accumulated before a flush
    private var aCount = 0
    private val accum = ByteArray(256)

    private fun maxcode(nBits: Int): Int = (1 shl nBits) - 1

    private fun charOut(c: Byte, outs: OutputStream) {
        accum[aCount++] = c
        if (aCount >= 254) flushChar(outs)
    }

    private fun clBlock(outs: OutputStream) {
        clHash(hsize)
        freeEnt = clearCode + 2
        clearFlg = true
        output(clearCode, outs)
    }

    private fun clHash(hsize: Int) {
        for (i in 0 until hsize) htab[i] = -1
    }

    fun encode(os: OutputStream) {
        os.write(initCodeSize) // write "initial code size" byte
        remaining = imgW * imgH // reset navigation variables
        curPixel = 0
        compress(initCodeSize + 1, os) // compress and write the pixel data
        os.write(0) // write block terminator
    }

    @Suppress("NestedBlockDepth") // faithful port of the public-domain GIFCOMPR.C hashing loop
    private fun compress(initBits: Int, outs: OutputStream) {
        var fcode: Int
        var c: Int
        var ent: Int
        var disp: Int
        val hShift: Int

        // Set up the globals: gInitBits - initial number of bits
        gInitBits = initBits

        // Set up the necessary values
        clearFlg = false
        nBits = gInitBits
        maxcode = maxcode(nBits)

        clearCode = 1 shl (initBits - 1)
        eofCode = clearCode + 1
        freeEnt = clearCode + 2

        aCount = 0 // clear packet

        ent = nextPixel()

        var hShiftTmp = 0
        fcode = hsize
        while (fcode < 65536) {
            hShiftTmp++
            fcode *= 2
        }
        hShift = 8 - hShiftTmp // set hash code range bound

        clHash(hsize) // clear hash table

        output(clearCode, outs)

        outerLoop@ while (true) {
            c = nextPixel()
            if (c == EOF) break

            fcode = (c shl maxbits) + ent
            var i = (c shl hShift) xor ent // xor hashing

            if (htab[i] == fcode) {
                ent = codetab[i]
                continue
            } else if (htab[i] >= 0) { // non-empty slot
                disp = hsize - i // secondary hash (after G. Knott)
                if (i == 0) disp = 1
                // probe loop (faithful port of the original goto-based probe)
                while (true) {
                    i -= disp
                    if (i < 0) i += hsize
                    if (htab[i] == fcode) {
                        ent = codetab[i]
                        continue@outerLoop
                    }
                    if (htab[i] < 0) break // found an empty slot
                }
            }
            // empty slot at i
            output(ent, outs)
            ent = c
            if (freeEnt < maxmaxcode) {
                codetab[i] = freeEnt++ // code -> hashtable
                htab[i] = fcode
            } else {
                clBlock(outs)
            }
        }
        // Put out the final code.
        output(ent, outs)
        output(eofCode, outs)
    }

    private fun flushChar(outs: OutputStream) {
        if (aCount > 0) {
            outs.write(aCount)
            outs.write(accum, 0, aCount)
            aCount = 0
        }
    }

    private fun nextPixel(): Int {
        if (remaining == 0) return EOF
        remaining--
        val pix = pixAry[curPixel++]
        return pix.toInt() and 0xff
    }

    private fun output(code: Int, outs: OutputStream) {
        curAccum = curAccum and masks[curBits]
        curAccum = if (curBits > 0) curAccum or (code shl curBits) else code
        curBits += nBits

        while (curBits >= 8) {
            charOut((curAccum and 0xff).toByte(), outs)
            curAccum = curAccum shr 8
            curBits -= 8
        }

        // If the next entry is going to be too big for the code size,
        // then increase it, if possible.
        if (freeEnt > maxcode || clearFlg) {
            if (clearFlg) {
                nBits = gInitBits
                maxcode = maxcode(nBits)
                clearFlg = false
            } else {
                nBits++
                maxcode = if (nBits == maxbits) maxmaxcode else maxcode(nBits)
            }
        }

        if (code == eofCode) {
            // At EOF, write the rest of the buffer.
            while (curBits > 0) {
                charOut((curAccum and 0xff).toByte(), outs)
                curAccum = curAccum shr 8
                curBits -= 8
            }
            flushChar(outs)
        }
    }
}

/**
 * NeuQuant Neural-Net Quantization Algorithm by Anthony Dekker, 1994.
 * Released for free use with the original copyright notice retained; widely vendored
 * in public-domain GIF encoders.
 */
private class NeuQuant(
    private val thepicture: ByteArray,
    private val lengthcount: Int,
    private val samplefac: Int,
) {
    companion object {
        private const val NETSIZE = 256 // number of colours used

        // four primes near 500 - assume no image has a length so large that it is divisible
        // by all four primes
        private const val PRIME1 = 499
        private const val PRIME2 = 491
        private const val PRIME3 = 487
        private const val PRIME4 = 503

        private const val MINPICTUREBYTES = 3 * PRIME4

        // network definitions
        private const val MAXNETPOS = NETSIZE - 1
        private const val NETBIASSHIFT = 4 // bias for colour values
        private const val NCYCLES = 100 // no. of learning cycles

        // defs for freq and bias
        private const val INTBIASSHIFT = 16 // bias for fractions
        private const val INTBIAS = 1 shl INTBIASSHIFT
        private const val GAMMASHIFT = 10 // gamma = 1024
        private const val BETASHIFT = 10
        private const val BETA = INTBIAS shr BETASHIFT // beta = 1/1024
        private const val BETAGAMMA = INTBIAS shl (GAMMASHIFT - BETASHIFT)

        // defs for decreasing radius factor
        private const val INITRAD = NETSIZE shr 3 // for 256 cols, radius starts
        private const val RADIUSBIASSHIFT = 6 // at 32.0 biased by 6 bits
        private const val RADIUSBIAS = 1 shl RADIUSBIASSHIFT
        private const val INITRADIUS = INITRAD * RADIUSBIAS // and decreases by a factor of 1/30
        private const val RADIUSDEC = 30

        // defs for decreasing alpha factor
        private const val ALPHABIASSHIFT = 10 // alpha starts at 1.0
        private const val INITALPHA = 1 shl ALPHABIASSHIFT

        // radbias and alpharadbias used for radpower calculation
        private const val RADBIASSHIFT = 8
        private const val RADBIAS = 1 shl RADBIASSHIFT
        private const val ALPHARADBSHIFT = ALPHABIASSHIFT + RADBIASSHIFT
        private const val ALPHARADBIAS = 1 shl ALPHARADBSHIFT
    }

    private var alphadec = 0 // biased by 10 bits

    // the network itself - [netsize][4]
    private val network = Array(NETSIZE) { IntArray(4) }

    private val netindex = IntArray(256) // for network lookup - really 256

    // bias and freq arrays for learning
    private val bias = IntArray(NETSIZE)
    private val freq = IntArray(NETSIZE)
    private val radpower = IntArray(INITRAD) // radpower for precomputation

    init {
        for (i in 0 until NETSIZE) {
            val p = network[i]
            val v = (i shl (NETBIASSHIFT + 8)) / NETSIZE
            p[0] = v
            p[1] = v
            p[2] = v
            freq[i] = INTBIAS / NETSIZE // 1/netsize
            bias[i] = 0
        }
    }

    private fun colorMap(): ByteArray {
        val map = ByteArray(3 * NETSIZE)
        val index = IntArray(NETSIZE)
        for (i in 0 until NETSIZE) index[network[i][3]] = i
        var k = 0
        for (i in 0 until NETSIZE) {
            val j = index[i]
            map[k++] = network[j][0].toByte()
            map[k++] = network[j][1].toByte()
            map[k++] = network[j][2].toByte()
        }
        return map
    }

    /** Insertion sort of network and building of netindex[0..255]. */
    private fun inxbuild() {
        var previouscol = 0
        var startpos = 0
        for (i in 0 until NETSIZE) {
            val p = network[i]
            var smallpos = i
            var smallval = p[1] // index on g
            // find smallest in i..netsize-1
            var j = i + 1
            while (j < NETSIZE) {
                val q = network[j]
                if (q[1] < smallval) { // index on g
                    smallpos = j
                    smallval = q[1]
                }
                j++
            }
            val q = network[smallpos]
            // swap p (i) and q (smallpos) entries
            if (i != smallpos) {
                var tmp = q[0]
                q[0] = p[0]
                p[0] = tmp
                tmp = q[1]
                q[1] = p[1]
                p[1] = tmp
                tmp = q[2]
                q[2] = p[2]
                p[2] = tmp
                tmp = q[3]
                q[3] = p[3]
                p[3] = tmp
            }
            // smallval entry is now in position i
            if (smallval != previouscol) {
                netindex[previouscol] = (startpos + i) shr 1
                for (k in previouscol + 1 until smallval) netindex[k] = i
                previouscol = smallval
                startpos = i
            }
        }
        netindex[previouscol] = (startpos + MAXNETPOS) shr 1
        for (j in previouscol + 1 until 256) netindex[j] = MAXNETPOS // really 256
    }

    /** Main Learning Loop. */
    private fun learn() {
        val samplefacLocal = if (lengthcount < MINPICTUREBYTES) 1 else samplefac
        alphadec = 30 + ((samplefacLocal - 1) / 3)
        val p = thepicture
        var pix = 0
        val lim = lengthcount
        val samplepixels = lengthcount / (3 * samplefacLocal)
        var delta = samplepixels / NCYCLES
        var alpha = INITALPHA
        var radius = INITRADIUS

        var rad = radius shr RADIUSBIASSHIFT
        if (rad <= 1) rad = 0
        for (i in 0 until rad) {
            radpower[i] = alpha * (((rad * rad - i * i) * RADBIAS) / (rad * rad))
        }

        val step: Int = when {
            lengthcount < MINPICTUREBYTES -> 3
            lengthcount % PRIME1 != 0 -> 3 * PRIME1
            lengthcount % PRIME2 != 0 -> 3 * PRIME2
            lengthcount % PRIME3 != 0 -> 3 * PRIME3
            else -> 3 * PRIME4
        }

        if (delta == 0) delta = 1

        var i = 0
        while (i < samplepixels) {
            val b = (p[pix].toInt() and 0xff) shl NETBIASSHIFT
            val g = (p[pix + 1].toInt() and 0xff) shl NETBIASSHIFT
            val r = (p[pix + 2].toInt() and 0xff) shl NETBIASSHIFT
            val j = contest(b, g, r)

            altersingle(alpha, j, b, g, r)
            if (rad != 0) alterneigh(rad, j, b, g, r) // alter neighbours

            pix += step
            if (pix >= lim) pix -= lengthcount

            i++
            if (delta == 0) delta = 1
            if (i % delta == 0) {
                alpha -= alpha / alphadec
                radius -= radius / RADIUSDEC
                rad = radius shr RADIUSBIASSHIFT
                if (rad <= 1) rad = 0
                for (k in 0 until rad) {
                    radpower[k] = alpha * (((rad * rad - k * k) * RADBIAS) / (rad * rad))
                }
            }
        }
    }

    /**
     * Search for BGR values 0..255 (after net is unbiased) and return colour index.
     */
    @Suppress("NestedBlockDepth") // faithful port of NeuQuant's bidirectional netindex search
    fun map(b: Int, g: Int, r: Int): Int {
        var bestd = 1000 // biggest possible dist is 256*3
        var best = -1
        var i = netindex[g] // index on g
        var j = i - 1 // start at netindex[g] and work outwards

        while (i < NETSIZE || j >= 0) {
            if (i < NETSIZE) {
                val p = network[i]
                var dist = p[1] - g // inx key
                if (dist >= bestd) {
                    i = NETSIZE // stop iter
                } else {
                    i++
                    if (dist < 0) dist = -dist
                    var a = p[0] - b
                    if (a < 0) a = -a
                    dist += a
                    if (dist < bestd) {
                        a = p[2] - r
                        if (a < 0) a = -a
                        dist += a
                        if (dist < bestd) {
                            bestd = dist
                            best = p[3]
                        }
                    }
                }
            }
            if (j >= 0) {
                val p = network[j]
                var dist = g - p[1] // inx key - reverse dif
                if (dist >= bestd) {
                    j = -1 // stop iter
                } else {
                    j--
                    if (dist < 0) dist = -dist
                    var a = p[0] - b
                    if (a < 0) a = -a
                    dist += a
                    if (dist < bestd) {
                        a = p[2] - r
                        if (a < 0) a = -a
                        dist += a
                        if (dist < bestd) {
                            bestd = dist
                            best = p[3]
                        }
                    }
                }
            }
        }
        return best
    }

    fun process(): ByteArray {
        learn()
        unbiasnet()
        inxbuild()
        return colorMap()
    }

    /** Unbias network to give byte values 0..255 and record position i to prepare for sort. */
    private fun unbiasnet() {
        for (i in 0 until NETSIZE) {
            network[i][0] = network[i][0] shr NETBIASSHIFT
            network[i][1] = network[i][1] shr NETBIASSHIFT
            network[i][2] = network[i][2] shr NETBIASSHIFT
            network[i][3] = i // record colour no
        }
    }

    /** Move adjacent neurons by precomputed alpha*(1-((i-j)^2/[r]^2)) in radpower[|i-j|]. */
    private fun alterneigh(rad: Int, i: Int, b: Int, g: Int, r: Int) {
        var lo = i - rad
        if (lo < -1) lo = -1
        var hi = i + rad
        if (hi > NETSIZE) hi = NETSIZE

        var j = i + 1
        var k = i - 1
        var m = 1
        while (j < hi || k > lo) {
            val a = radpower[m++]
            if (j < hi) {
                val p = network[j++]
                p[0] -= (a * (p[0] - b)) / ALPHARADBIAS
                p[1] -= (a * (p[1] - g)) / ALPHARADBIAS
                p[2] -= (a * (p[2] - r)) / ALPHARADBIAS
            }
            if (k > lo) {
                val p = network[k--]
                p[0] -= (a * (p[0] - b)) / ALPHARADBIAS
                p[1] -= (a * (p[1] - g)) / ALPHARADBIAS
                p[2] -= (a * (p[2] - r)) / ALPHARADBIAS
            }
        }
    }

    /** Move neuron i towards biased (b,g,r) by factor alpha. */
    private fun altersingle(alpha: Int, i: Int, b: Int, g: Int, r: Int) {
        val n = network[i]
        n[0] -= (alpha * (n[0] - b)) / INITALPHA
        n[1] -= (alpha * (n[1] - g)) / INITALPHA
        n[2] -= (alpha * (n[2] - r)) / INITALPHA
    }

    /** Search for biased BGR values. */
    private fun contest(b: Int, g: Int, r: Int): Int {
        var bestd = Int.MAX_VALUE
        var bestbiasd = bestd
        var bestpos = -1
        var bestbiaspos = bestpos

        for (i in 0 until NETSIZE) {
            val n = network[i]
            var dist = n[0] - b
            if (dist < 0) dist = -dist
            var a = n[1] - g
            if (a < 0) a = -a
            dist += a
            a = n[2] - r
            if (a < 0) a = -a
            dist += a
            if (dist < bestd) {
                bestd = dist
                bestpos = i
            }
            val biasdist = dist - (bias[i] shr (INTBIASSHIFT - NETBIASSHIFT))
            if (biasdist < bestbiasd) {
                bestbiasd = biasdist
                bestbiaspos = i
            }
            val betafreq = freq[i] shr BETASHIFT
            freq[i] -= betafreq
            bias[i] += betafreq shl GAMMASHIFT
        }
        freq[bestpos] += BETA
        bias[bestpos] -= BETAGAMMA
        return bestbiaspos
    }
}
