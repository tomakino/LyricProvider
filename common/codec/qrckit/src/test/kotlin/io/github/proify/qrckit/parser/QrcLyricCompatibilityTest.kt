/*
 * Copyright 2026 Proify, Tomakino
 * Licensed under the Apache License, Version 2.0
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package io.github.proify.qrckit.parser

import io.github.proify.qrckit.decrypt.QrcEncrypter
import io.github.proify.qrckit.parser.model.ParsedLyric
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QrcLyricCompatibilityTest {

    @Test
    fun plaintextLrcTranslationWithEncryptedQrcLyrics() {
        val qrcXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <QrcInfos>
            <QrcHeadInfo SaveTime="208" Version="100"/>
            <LyricInfo LyricCount="1">
            <Lyric_1 LyricType="1" LyricContent="[ti:Attention]
            [ar:Charlie Puth]
            [0,2000]//(0,2000)
            [9329,2100]You've (9329,500)been (9829,500)runnin'(10329,1100)
            [11464,2500]Spreadin' (11464,800)all (12264,1700)that"/>
            </LyricInfo>
            </QrcInfos>
        """.trimIndent()
        val encryptedContent = requireNotNull(QrcEncrypter.encrypt(qrcXml))

        val plainTransLrc = """
            [ti:Attention]
            [ar:Charlie Puth]
            [00:00.00]//
            [00:09.32]你四处不断地奔波
            [00:11.46]抹黑造谣我的名声
        """.trimIndent()

        val xml = """
            <lyric>
              <content type="file" mime="file"><![CDATA[$encryptedContent]]></content>
              <contentts type="file" mime="file"><![CDATA[$plainTransLrc]]></contentts>
              <contentroma type="file" mime="file"><![CDATA[]]></contentroma>
            </lyric>
        """.trimIndent()

        val parsed = QrcLyricResponse("212675634", xml).parsedLyric
        val lines = parsed.richLyricLines
        assertEquals(3, lines.size)
        assertNull(lines[0].translation)
        assertEquals("你四处不断地奔波", lines[1].translation)
        assertEquals("抹黑造谣我的名声", lines[2].translation)
    }

    @Test
    fun encryptedHexTranslationStillDecryptedForBackwardCompatibility() {
        val qrcXml = """
            <QrcInfos><LyricInfo LyricCount="1">
            <Lyric_1 LyricType="1" LyricContent="[1000,2000]Hello(1000,1000) world(2000,1000)"/>
            </LyricInfo></QrcInfos>
        """.trimIndent()
        val transLrc = "[00:01.00]你好世界"

        val xml = """
            <lyric>
              <content><![CDATA[${QrcEncrypter.encrypt(qrcXml)}]]></content>
              <contentts><![CDATA[${QrcEncrypter.encrypt(transLrc)}]]></contentts>
            </lyric>
        """.trimIndent()

        val lines = QrcLyricResponse("1", xml).parsedLyric.richLyricLines
        assertEquals(1, lines.size)
        assertEquals("Hello world", lines[0].text)
        assertEquals("你好世界", lines[0].translation)
    }

    @Test
    fun encryptedQrcXmlRomaParsedCorrectly() {
        val qrcMain = """
            <QrcInfos><LyricInfo LyricCount="1">
            <Lyric_1 LyricType="1" LyricContent="[132,1200]春(132,400)娇(532,400)志(932,200)明(1132,200)"/>
            </LyricInfo></QrcInfos>
        """.trimIndent()
        val qrcRoma = """
            <QrcInfos><LyricInfo LyricCount="1">
            <Lyric_1 LyricType="1" LyricContent="[132,1200]ceon1 (132,400)giu1 (532,400)zi3 (932,200)ming4(1132,200)"/>
            </LyricInfo></QrcInfos>
        """.trimIndent()

        val xml = """
            <lyric>
              <content><![CDATA[${QrcEncrypter.encrypt(qrcMain)}]]></content>
              <contentts><![CDATA[]]></contentts>
              <contentroma><![CDATA[${QrcEncrypter.encrypt(qrcRoma)}]]></contentroma>
            </lyric>
        """.trimIndent()

        val lines = QrcLyricResponse("205357640", xml).parsedLyric.richLyricLines
        assertEquals(1, lines.size)
        assertEquals("春娇志明", lines[0].text)
        assertNull(lines[0].translation)
        assertNotNull(lines[0].roma)
        assertTrue(lines[0].roma!!.contains("ceon1"))
    }

    @Test
    fun plaintextQrcXmlAndPlaintextLrcContentSupported() {
        val plainQrcXml = """
            <QrcInfos><LyricInfo LyricCount="1">
            <Lyric_1 LyricType="1" LyricContent="[5000,2000]Line(5000,1000) one(6000,1000)"/>
            </LyricInfo></QrcInfos>
        """.trimIndent()
        val plainTrans = "[00:05.00]第一行"

        val qrcXmlResponse = QrcLyricResponse(
            "2",
            "<lyric><content>$plainQrcXml</content><contentts>$plainTrans</contentts></lyric>"
        ).parsedLyric
        assertEquals("Line one", qrcXmlResponse.richLyricLines[0].text)
        assertEquals("第一行", qrcXmlResponse.richLyricLines[0].translation)

        val lrcMain = "[00:10.00]Simple line"
        val lrcTrans = "[00:10.00]简单一行"
        val lrcLines = ParsedLyric(lrcMain, lrcTrans, null).richLyricLines
        assertEquals(1, lrcLines.size)
        assertEquals("Simple line", lrcLines[0].text)
        assertEquals("简单一行", lrcLines[0].translation)
    }

    @Test
    fun emptyContenttsWithoutCdataDoesNotBleedIntoContentroma() {
        val qrcMain = """
            <QrcInfos><LyricInfo LyricCount="1">
            <Lyric_1 LyricType="1" LyricContent="[1000,1000]Test(1000,1000)"/>
            </LyricInfo></QrcInfos>
        """.trimIndent()
        val romaLrc = "[00:01.00]tesuto"

        val xmlEmptyPair = """
            <lyric>
              <content><![CDATA[${QrcEncrypter.encrypt(qrcMain)}]]></content>
              <contentts></contentts>
              <contentroma><![CDATA[$romaLrc]]></contentroma>
            </lyric>
        """.trimIndent()
        val parsed1 = QrcLyricResponse("3", xmlEmptyPair).parsedLyric
        assertNull(parsed1.translationRaw)
        assertEquals(romaLrc, parsed1.romaRaw)
        assertEquals("tesuto", parsed1.richLyricLines[0].roma)
        assertNull(parsed1.richLyricLines[0].translation)

        val xmlSelfClosing = """
            <lyric>
              <content><![CDATA[${QrcEncrypter.encrypt(qrcMain)}]]></content>
              <contentts/>
              <contentroma><![CDATA[$romaLrc]]></contentroma>
            </lyric>
        """.trimIndent()
        val parsed2 = QrcLyricResponse("4", xmlSelfClosing).parsedLyric
        assertNull(parsed2.translationRaw)
        assertEquals(romaLrc, parsed2.romaRaw)
    }

    @Test
    fun corruptedHexDoesNotLeakRawHexAsLyrics() {
        val corruptedHex = "0123456789ABCDEF0123456789ABCDEF"
        val xml = """
            <lyric>
              <content><![CDATA[[00:01.00]Original line]]></content>
              <contentts><![CDATA[$corruptedHex]]></contentts>
            </lyric>
        """.trimIndent()

        val parsed = QrcLyricResponse("5", xml).parsedLyric
        assertNull(parsed.translationRaw)
        assertNull(parsed.richLyricLines[0].translation)
    }
}
