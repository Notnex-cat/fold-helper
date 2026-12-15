package com.notnex.foldhelper

import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Виртуальная HID-клавиатура через /dev/uhid (как в scrcpy). Работает в shell-процессе: у shell есть группа uhid.
 * Структуры — из linux/uhid.h, все поля little-endian, структура packed.
 */
class Uhid {
    private var out: FileOutputStream? = null

    @Synchronized
    fun open() {
        if (out != null) return
        val stream = FileOutputStream("/dev/uhid")
        out = stream
        val event = newEvent(UHID_CREATE2)
        // Позиции после type: name[128] phys[64] uniq[64] rd_size u16 bus u16 vendor u32 product u32 version u32 country u32 rd_data[4096]
        event.position(4)
        event.put(NAME.toByteArray(), 0, minOf(NAME.length, 127))
        event.position(4 + 128 + 64 + 64)
        event.putShort(DESCRIPTOR.size.toShort())
        event.putShort(BUS_USB)
        event.putInt(VENDOR)
        event.putInt(PRODUCT)
        event.putInt(0) // version
        event.putInt(0) // country
        event.put(DESCRIPTOR)
        stream.write(event.array())
    }

    /** Отчёт boot-клавиатуры: модификаторы, 0, до 6 кодов. */
    @Synchronized
    fun input(report: ByteArray) {
        val stream = out ?: return
        val event = newEvent(UHID_INPUT2)
        event.position(4)
        event.putShort(report.size.toShort())
        event.put(report)
        stream.write(event.array())
    }

    @Synchronized
    fun close() {
        val stream = out ?: return
        out = null
        try {
            stream.write(newEvent(UHID_DESTROY).array())
        } catch (e: Exception) {
            // Устройство могло уже исчезнуть вместе с процессом
        }
        stream.close()
    }

    /** Буфер ровно размером struct uhid_event: 4 байта type + самый большой член union (uhid_create2_req, 4372). */
    private fun newEvent(type: Int): ByteBuffer =
        ByteBuffer.allocate(EVENT_SIZE).order(ByteOrder.LITTLE_ENDIAN).also { it.putInt(type) }

    companion object {
        const val NAME = "Fold Helper Keyboard"
        private const val UHID_DESTROY = 1
        private const val UHID_CREATE2 = 11
        private const val UHID_INPUT2 = 12
        const val EVENT_SIZE = 4376 // sizeof(struct uhid_event), packed: 4 + 4372; длиннее нельзя — хвост ушёл бы отдельной записью
        private const val BUS_USB: Short = 0x03
        private const val VENDOR = 0x18d1
        private const val PRODUCT = 0x4fd2 // 0x4fd1 занят: на нём навсегда остался override раскладки от прототипа

        /** Стандартный дескриптор boot-клавиатуры: 8 бит модификаторов, резерв, 5 светодиодов, 6 кодов 0..0x65. */
        private val DESCRIPTOR = intArrayOf(
            0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01,
            0x75, 0x01, 0x95, 0x08, 0x81, 0x02, 0x95, 0x01, 0x75, 0x08, 0x81, 0x01,
            0x95, 0x05, 0x75, 0x01, 0x05, 0x08, 0x19, 0x01, 0x29, 0x05, 0x91, 0x02, 0x95, 0x01, 0x75, 0x03, 0x91, 0x01,
            0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x81, 0x00,
            0xC0,
        ).let { values -> ByteArray(values.size) { values[it].toByte() } }
    }
}
