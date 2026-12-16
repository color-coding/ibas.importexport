package org.colorcoding.ibas.importexport.transformer.template;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;

import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Comment;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/** Excel 文件读取者（工作簿模式）。 */
public class ExcelReader extends FileReader {

	private ExcelSheet data;
	private final DataFormatter formatter = new DataFormatter();

	public ExcelReader() {
		formatter.setUseCachedValuesForFormulaCells(true);
	}

	@Override
	public void read(File file) throws ReadFileException, IOException {
		if (getTemplate() == null) {
			return;
		}
		try (OPCPackage pkg = OPCPackage.open(file, PackageAccess.READ);
				XSSFWorkbook workbook = new XSSFWorkbook(pkg)) {
			for (Sheet sheet : workbook) {
				data = new ExcelSheet(getTemplate(), sheet.getSheetName(), workbook.isDate1904());
				resolvingHead(sheet);
				if (data.headerRow() >= 0) {
					resolvingObject(sheet);
					resolvingDatas(sheet);
				}
				data.finish();
			}
			ExcelSheet.requireTemplate(getTemplate());
		} catch (Exception e) {
			throw new ReadFileException(e);
		} finally {
			data = null;
		}
	}

	protected void resolvingHead(Sheet sheet) throws ResolvingException {
		for (Row row : sheet) {
			readHeader(row);
			if (data.headerRow() >= 0) {
				getTemplate().setEndingRow(sheet.getLastRowNum());
				return;
			}
		}
	}

	protected void resolvingObject(Sheet sheet) throws ResolvingException {
		for (int index = data.headerRow() + 1; index <= data.headerRow() + 2; index++) {
			Row row = sheet.getRow(index);
			if (row != null) {
				readHeader(row);
			}
		}
	}

	private void readHeader(Row row) throws ResolvingException {
		data.startRow(row.getRowNum());
		for (Cell cell : row) {
			Comment note = cell.getCellComment();
			String text = null;
			if (note != null && note.getString() != null) {
				text = note.getString().getString();
			}
			data.header(cell.getColumnIndex(), cleanCellValue(formatter.formatCellValue(cell)), text);
		}
		data.endRow();
	}

	protected boolean isEmptyRow(Row row) {
		for (Cell cell : row) {
			if (cell.getCellType() != CellType.BLANK) {
				return false;
			}
		}
		return true;
	}

	protected void resolvingDatas(Sheet sheet) throws ResolvingException {
		for (Row row : sheet) {
			if (row.getRowNum() <= data.headerRow() + 2 || isEmptyRow(row)) {
				continue;
			}
			data.startRow(row.getRowNum());
			for (Cell cell : row) {
				int column = cell.getColumnIndex();
				Class<?> type = data.type(column);
				data.value(column, readValue(cell, type));
			}
			data.endRow();
		}
	}

	private String readValue(Cell cell, Class<?> type) {
		CellType cellType = cell.getCellType();
		if (cellType == CellType.FORMULA) {
			cellType = cell.getCachedFormulaResultType();
		}
		if (cellType == CellType.ERROR) {
			data.cellError(cell.getColumnIndex());
			return null;
		}
		if (type == String.class) {
			return cleanCellValue(formatter.formatCellValue(cell));
		}
		if (cellType == CellType.STRING) {
			return cleanCellValue(cell.getStringCellValue());
		}
		if (cellType == CellType.BOOLEAN) {
			return Boolean.toString(cell.getBooleanCellValue());
		}
		if (cellType == CellType.NUMERIC) {
			double value = cell.getNumericCellValue();
			return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
		}
		return null;
	}
}
