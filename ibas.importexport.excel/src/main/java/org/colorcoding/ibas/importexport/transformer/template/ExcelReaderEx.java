package org.colorcoding.ibas.importexport.transformer.template;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.usermodel.Comment;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler.SheetContentsHandler;
import org.w3c.dom.Element;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;

import org.colorcoding.ibas.bobas.data.DateTime;

/**
 * Excel文件读取者（xml事件驱动模式）
 * 
 * @author Niuren.Zhu
 *
 */
public class ExcelReaderEx extends FileReader implements SheetContentsHandler {

	protected static class Cell {
		public String value;
		public String comment;
	}

	private final List<Cell> cells = new ArrayList<>();
	private ExcelSheet sheet;
	private int column;
	private BigDecimal number;

	@Override
	public void read(File file) throws ReadFileException, IOException {
		if (this.getTemplate() == null) {
			return;
		}
		try (OPCPackage pkg = OPCPackage.open(file.getPath(), PackageAccess.READ)) {
			ReadOnlySharedStringsTable strings = new ReadOnlySharedStringsTable(pkg);
			XSSFReader reader = new XSSFReader(pkg);
			XSSFReader.SheetIterator sheets = (XSSFReader.SheetIterator) reader.getSheetsData();
			boolean date1904 = false;
			try (InputStream workbook = reader.getWorkbookData()) {
				Element properties = (Element) XMLHelper.newDocumentBuilder().parse(workbook)
						.getElementsByTagNameNS("*", "workbookPr").item(0);
				if (properties != null) {
					String flag = properties.getAttribute("date1904");
					date1904 = "1".equals(flag) || Boolean.parseBoolean(flag);
				}
			}
			final boolean use1904 = date1904;
			DataFormatter formatter = new DataFormatter() {
				@Override
				public String formatRawCellContents(double value, int formatIndex, String formatString) {
					// 数值属性使用格式化之前的值，避免 Excel 显示格式隐藏小数或引入千分位。
					number = BigDecimal.valueOf(value);
					return super.formatRawCellContents(value, formatIndex, formatString, use1904);
				}
			};
			while (sheets.hasNext()) {
				try (InputStream stream = sheets.next()) {
					sheet = new ExcelSheet(getTemplate(), sheets.getSheetName(), date1904);
					XMLReader parser = XMLHelper.newXMLReader();
					parser.setContentHandler(new XSSFSheetXMLHandler(reader.getStylesTable(), sheets.getSheetComments(),
							strings, this, formatter, false) {
						@Override
						public void startElement(String uri, String localName, String qName, Attributes attributes)
								throws SAXException {
							// 依据 Excel 错误类型判断，保留内容为 ERROR:... 的普通文本。
							if ("c".equals(localName) && "e".equals(attributes.getValue("t")) && !sheet.inHeader()) {
								String ref = attributes.getValue("r");
								sheet.cellError(ref == null ? column + 1 : new CellReference(ref).getCol());
							}
							super.startElement(uri, localName, qName, attributes);
						}
					});
					parser.parse(new InputSource(stream));
					sheet.finish();
				}
			}
			ExcelSheet.requireTemplate(getTemplate());
		} catch (Exception e) {
			throw new ReadFileException(e);
		} finally {
			cells.clear();
			sheet = null;
		}
	}

	@Override
	public void startRow(int rowNum) {
		cells.clear();
		column = -1;
		number = null;
		sheet.startRow(rowNum);
	}

	@Override
	public void endRow(int rowNum) {
		try {
			if (sheet.headerRow() < 0) {
				resolvingHead(cells);
			} else if (rowNum == sheet.headerRow() + 1) {
				resolvingObject(cells);
			} else if (rowNum == sheet.headerRow() + 2) {
				resolvingProperty(cells);
			} else if (!sheet.inHeader()) {
				resolvingData(cells);
			}
		} catch (ResolvingException e) {
			throw new IllegalStateException(e);
		}
	}

	@Override
	public void cell(String reference, String formattedValue, Comment comment) {
		column = reference == null ? column + 1 : new CellReference(reference).getCol();
		// POI 可能先补发前面空白格的批注，保留原始数值直到实际单元格回调。
		BigDecimal raw = null;
		if (formattedValue != null) {
			raw = number;
			number = null;
		}
		Cell cell = new Cell();
		if (comment != null && comment.getString() != null) {
			cell.comment = comment.getString().getString();
		}
		Class<?> type = sheet.type(column);
		if (raw != null && (type == Boolean.class || type == DateTime.class
				|| (type != null && Number.class.isAssignableFrom(type)))) {
			cell.value = raw.stripTrailingZeros().toPlainString();
		} else if (formattedValue != null) {
			cell.value = cleanCellValue(formattedValue);
		}
		while (cells.size() <= column) {
			cells.add(null);
		}
		cells.set(column, cell);
	}

	protected void resolvingHead(List<Cell> cells) throws ResolvingException {
		readHeader(cells);
	}

	protected void resolvingObject(List<Cell> cells) throws ResolvingException {
		readHeader(cells);
	}

	protected void resolvingProperty(List<Cell> cells) throws ResolvingException {
		readHeader(cells);
		sheet.endRow();
	}

	private void readHeader(List<Cell> cells) throws ResolvingException {
		for (int i = 0; i < cells.size(); i++) {
			Cell cell = cells.get(i);
			if (cell != null) {
				sheet.header(i, cell.value, cell.comment);
			}
		}
	}

	protected void resolvingData(List<Cell> cells) throws ResolvingException {
		for (int i = 0; i < cells.size(); i++) {
			Cell cell = cells.get(i);
			if (cell != null) {
				sheet.value(i, cell.value);
			}
		}
		sheet.endRow();
	}

	@Override
	public void headerFooter(String text, boolean isHeader, String tagName) {
	}
}
