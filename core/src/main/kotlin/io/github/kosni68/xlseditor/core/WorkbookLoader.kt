package io.github.kosni68.xlseditor.core

import org.apache.poi.EncryptedDocumentException
import org.apache.poi.OldFileFormatException
import org.apache.poi.hssf.record.crypto.Biff8EncryptionKey
import org.apache.poi.hssf.usermodel.HSSFWorkbook
import org.apache.poi.ooxml.POIXMLException
import org.apache.poi.openxml4j.exceptions.NotOfficeXmlFileException
import org.apache.poi.openxml4j.exceptions.ODFNotOfficeXmlFileException
import org.apache.poi.poifs.crypt.Decryptor
import org.apache.poi.poifs.crypt.EncryptionInfo
import org.apache.poi.poifs.filesystem.FileMagic
import org.apache.poi.poifs.filesystem.POIFSFileSystem
import org.apache.poi.ss.usermodel.Workbook
import org.apache.poi.xssf.XLSBUnsupportedException
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.IOException
import java.io.InputStream

/** The file is encrypted: it opens with the right password. */
class PasswordRequiredException(val wrongPassword: Boolean) : IOException("password required")

/** The file is not an .xls or .xlsx workbook the editor can open. */
class UnsupportedFileException(val reason: Reason, cause: Throwable? = null) :
    IOException(reason.name + (cause?.message?.let { ": $it" } ?: ""), cause) {
    enum class Reason { XLSB, ODS, STRICT_OOXML, OLD_EXCEL, HTML, XML_2003, NOT_A_SPREADSHEET, DAMAGED }
}

/** Detects the format from the content (not the name) and opens the workbook. */
internal object WorkbookLoader {
    class Loaded(val workbook: Workbook, val format: SpreadsheetFormat, val password: String?)

    fun load(input: InputStream, password: String?): Loaded {
        val stream = FileMagic.prepareToCheckMagic(input)
        return when (FileMagic.valueOf(stream)) {
            FileMagic.OOXML -> Loaded(openXlsx(stream), SpreadsheetFormat.XLSX, null)
            FileMagic.OLE2 -> openOle2(stream, password)
            FileMagic.HTML -> throw UnsupportedFileException(UnsupportedFileException.Reason.HTML)
            FileMagic.XML -> throw UnsupportedFileException(UnsupportedFileException.Reason.XML_2003)
            FileMagic.BIFF2, FileMagic.BIFF3, FileMagic.BIFF4 ->
                throw UnsupportedFileException(UnsupportedFileException.Reason.OLD_EXCEL)
            else -> throw UnsupportedFileException(UnsupportedFileException.Reason.NOT_A_SPREADSHEET)
        }
    }

    private fun openXlsx(stream: InputStream): XSSFWorkbook = try {
        XSSFWorkbook(stream)
    } catch (e: XLSBUnsupportedException) {
        throw UnsupportedFileException(UnsupportedFileException.Reason.XLSB, e)
    } catch (e: ODFNotOfficeXmlFileException) {
        throw UnsupportedFileException(UnsupportedFileException.Reason.ODS, e)
    } catch (e: NotOfficeXmlFileException) {
        throw UnsupportedFileException(UnsupportedFileException.Reason.NOT_A_SPREADSHEET, e)
    } catch (e: POIXMLException) {
        val strict = e.message?.contains("Strict", ignoreCase = true) == true
        throw UnsupportedFileException(
            if (strict) UnsupportedFileException.Reason.STRICT_OOXML else UnsupportedFileException.Reason.DAMAGED,
            e,
        )
    }

    private fun openOle2(stream: InputStream, password: String?): Loaded {
        val fs = POIFSFileSystem(stream)
        val root = fs.root
        if (root.hasEntry(Decryptor.DEFAULT_POIFS_ENTRY)) {
            // An encrypted .xlsx is stored inside an OLE2 container.
            fs.use {
                val decryptor = Decryptor.getInstance(EncryptionInfo(fs))
                val used = listOfNotNull(password, Decryptor.DEFAULT_PASSWORD).firstOrNull { decryptor.verifyPassword(it) }
                    ?: throw PasswordRequiredException(wrongPassword = password != null)
                val workbook = decryptor.getDataStream(fs).use { openXlsx(it) }
                return Loaded(workbook, SpreadsheetFormat.XLSX, used.takeIf { it != Decryptor.DEFAULT_PASSWORD })
            }
        }
        Biff8EncryptionKey.setCurrentUserPassword(password)
        try {
            return Loaded(HSSFWorkbook(root, true), SpreadsheetFormat.XLS, password)
        } catch (_: EncryptedDocumentException) {
            throw PasswordRequiredException(wrongPassword = password != null)
        } catch (e: OldFileFormatException) {
            throw UnsupportedFileException(UnsupportedFileException.Reason.OLD_EXCEL, e)
        } catch (e: IllegalArgumentException) {
            // No workbook stream: another OLE2 document (.doc, .msg...).
            throw UnsupportedFileException(UnsupportedFileException.Reason.NOT_A_SPREADSHEET, e)
        } finally {
            Biff8EncryptionKey.setCurrentUserPassword(null)
        }
    }
}
