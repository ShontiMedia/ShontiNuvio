package com.nuvio.app.shonti.dub

import java.io.Closeable
import java.io.File

/** Native side in androidApp/src/main/cpp/shonti_dub.c; names must stay in step with it. */
internal object ShontiDubOrt {
    init {
        System.loadLibrary("onnxruntime")
        System.loadLibrary("shonti_dub")
        init()
    }

    private external fun init()
    external fun open(path: String, threads: Int): Long
    external fun close(handle: Long)
    external fun metadata(handle: Long, key: String): ByteArray?
    external fun run(
        handle: Long,
        inputNames: Array<String>,
        inputs: Array<Any>,
        shapes: Array<LongArray>,
        outputNames: Array<String>,
    ): Array<FloatArray>
}

/** One loaded model. Used from a single thread. */
internal class ShontiDubSession(file: File, threads: Int) : Closeable {
    private var handle = ShontiDubOrt.open(file.absolutePath, threads)

    fun metadata(key: String): String? = ShontiDubOrt.metadata(handle, key)?.toString(Charsets.UTF_8)

    fun run(outputs: Array<String>, vararg inputs: Tensor): Array<FloatArray> {
        check(handle != 0L) { "Model is closed" }
        return ShontiDubOrt.run(
            handle,
            Array(inputs.size) { inputs[it].name },
            Array(inputs.size) { inputs[it].data },
            Array(inputs.size) { inputs[it].shape },
            outputs,
        )
    }

    override fun close() {
        val open = handle
        handle = 0L
        if (open != 0L) ShontiDubOrt.close(open)
    }

    /** [data] is a LongArray or a FloatArray. */
    class Tensor(val name: String, val data: Any, vararg val shape: Long)
}
