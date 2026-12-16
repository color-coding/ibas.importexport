package org.colorcoding.ibas.importexport.excel;

import java.io.File;
import java.io.FileOutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Comment;
import org.apache.poi.ss.usermodel.Drawing;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import org.colorcoding.ibas.bobas.bo.IBusinessObject;
import org.colorcoding.ibas.bobas.data.DateTime;
import org.colorcoding.ibas.bobas.data.emYesNo;
import org.colorcoding.ibas.bobas.exception.BasRuntimeException;
import org.colorcoding.ibas.importexport.bo.exporttemplate.ExportTemplate;
import org.colorcoding.ibas.importexport.bo.exporttemplate.ExportTemplateItem;
import org.colorcoding.ibas.importexport.bo.exporttemplate.IExportTemplateItem;
import org.colorcoding.ibas.importexport.repository.updater.ModifyUpdater;
import org.colorcoding.ibas.importexport.transformer.ExcelTransformer;
import org.colorcoding.ibas.importexport.transformer.TransformException;
import org.colorcoding.ibas.importexport.transformer.template.ExcelReader;
import org.colorcoding.ibas.importexport.transformer.template.ExcelReaderEx;
import org.colorcoding.ibas.importexport.transformer.template.ExcelWriter;
import org.colorcoding.ibas.importexport.transformer.template.FileReader;
import org.colorcoding.ibas.importexport.transformer.template.ReadFileException;
import org.colorcoding.ibas.importexport.transformer.template.ResolvingException;
import org.colorcoding.ibas.importexport.transformer.template.Template;
import org.colorcoding.ibas.importexport.transformer.template.WriteFileException;

/**
 * Excel 导入测试。
 *
 * <p>覆盖 TX-E10 ~ TX-E56，验证主从分组、工作表绑定、类型转换和分批解析。</p>
 * <p>通过 {@link ExcelReader} 和 {@link ExcelReaderEx} 核对读取结果，
 * 并验证 {@link ExcelTransformer} 的导入行为。</p>
 */
public class TestExcelImport extends AbstractExcelTestCase {

	/** 将模板绑定信息写入表头批注。 */
	private static void header(Row row, int column, String type, String field, Class<?> clazz) {
		Cell cell = row.createCell(column);
		cell.setCellValue(field);
		Drawing<?> drawing = row.getSheet().createDrawingPatriarch();
		Comment note = drawing.createCellComment(
				drawing.createAnchor(0, 0, 0, 0, column, row.getRowNum(), column + 1, row.getRowNum() + 1));
		note.setAuthor(Template.TEMPLATE_NAME);
		String text = String.format("type: %s%npath: %s%nclass: %s", type, field, clazz.getName());
		note.setString(row.getSheet().getWorkbook().getCreationHelper().createRichTextString(text));
		cell.setCellComment(note);
	}

	/** 创建带明细的模板，reverse 控制是否交换 Name 和 Notes 两列。 */
	private static Sheet sheet(XSSFWorkbook book, boolean reverse) {
		Sheet sheet = book.createSheet();
		header(sheet.createRow(0), 0, "Head", "ExportTemplate", ExportTemplate.class);
		Row root = sheet.createRow(1);
		header(root, 0, "Object", "ExportTemplate", ExportTemplate.class);
		header(root, 3, "Object", "ExportTemplate.Repetitions[]", ExportTemplateItem.class);
		Row fields = sheet.createRow(2);
		header(fields, 0, "Property", reverse ? "Notes" : "Name", String.class);
		header(fields, 1, "Property", reverse ? "Name" : "Notes", String.class);
		header(fields, 2, "Property", "Width", Integer.class);
		header(fields, 3, "Property", "ItemID", String.class);
		return sheet;
	}

	/** 追加一行数据，null 表示该列没有单元格。 */
	private static void add(Sheet sheet, String... values) {
		Row row = sheet.createRow(sheet.getLastRowNum() + 1);
		for (int i = 0; i < values.length; ++i) {
			if (values[i] != null) {
				row.createCell(i).setCellValue(values[i]);
			}
		}
	}

	private File file;
	private XSSFWorkbook book;

	@Override
	protected void setUp() throws Exception {
		file = File.createTempFile("import-", ".xlsx");
		book = new XSSFWorkbook();
	}

	@Override
	protected void tearDown() throws Exception {
		book.close();
		Files.deleteIfExists(file.toPath());
	}

	private void write() throws Exception {
		try (FileOutputStream out = new FileOutputStream(file)) {
			book.write(out);
		}
	}

	private IBusinessObject[] read(FileReader reader) throws Exception {
		Template input = new Template();
		reader.setTemplate(input);
		reader.read(file);
		return input.resolving();
	}

	// ==================================================================
	// TX-E10 合并连续明细的表头，保留重复明细和独立表头
	// ==================================================================

	public void testTX_E10_RepeatedDetailAndSparseParents() throws Exception {
		Sheet sheet = sheet(book, false);
		for (String item : new String[] { "A", "B", "A", "A" }) {
			add(sheet, "Parent", "Memo", "10", item);
		}
		add(sheet, "Parent");
		add(sheet, "Parent");
		add(sheet, " \u00A0\uFEFF ");
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			String context = reader.getClass().getSimpleName();
			IBusinessObject[] result = read(reader);
			assertEquals(context + " Imported parent count.", 3, result.length);
			ExportTemplate first = (ExportTemplate) result[0];
			assertEquals(context + " Repeated detail count.", 4, first.getRepetitions().size());
			assertEquals(context + " Third item ID.", "A", first.getRepetitions().get(2).getItemID());
			assertEquals(context + " Fourth item ID.", "A", first.getRepetitions().get(3).getItemID());
		}
	}

	// ==================================================================
	// TX-E11 主键留空时多次读取，主从分组保持一致
	// ==================================================================

	public void testTX_E11_RepeatedImportWithBlankParentKey() throws Exception {
		Sheet sheet = sheet(book, false);
		sheet.getRow(2).getCell(1).removeCellComment();
		header(sheet.getRow(2), 1, "Property", "ObjectKey", Integer.class);
		add(sheet, "First", null, "10", "A");
		add(sheet, "First", null, "10", "B");
		add(sheet, "Second", "42", "20", "C");
		add(sheet, "Second", null, null, "D");
		add(sheet, "Second", "43", "20", "E");
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			for (int attempt = 0; attempt < 3; attempt++) {
				String context = reader.getClass().getSimpleName() + " run " + (attempt + 1);
				IBusinessObject[] result = read(reader);
				assertEquals(context + " Parent count.", 3, result.length);
				assertEquals(context + " Details with blank keys.",
						2, ((ExportTemplate) result[0]).getRepetitions().size());
				assertEquals(context + " Details with omitted keys.",
						2, ((ExportTemplate) result[1]).getRepetitions().size());
				assertEquals(context + " Distinct parent key.",
						Integer.valueOf(43), ((ExportTemplate) result[2]).getObjectKey());
			}
		}
	}

	// ==================================================================
	// TX-E12 跳过空白表和无模板标识的说明表
	// ==================================================================

	public void testTX_E12_IgnoreUnmarkedSheets() throws Exception {
		add(book.createSheet("Readme"), "Instructions");
		add(sheet(book, false), "First", "Memo", "10", "A");
		book.createSheet("Blank");
		add(sheet(book, true), "More", "Second", "20", "B");
		add(book.createSheet("Notes"), "Notes");
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			String context = reader.getClass().getSimpleName();
			IBusinessObject[] result = read(reader);
			assertEquals(context + " Imported data sheet count.", 2, result.length);
			assertEquals(context + " First sheet name field.", "First", ((ExportTemplate) result[0]).getName());
			assertEquals(context + " Second sheet name field.", "Second", ((ExportTemplate) result[1]).getName());
		}
	}

	// ==================================================================
	// TX-E13 工作簿没有导入模板时抛出异常
	// ==================================================================

	public void testTX_E13_WorkbookWithoutTemplateFails() throws Exception {
		add(book.createSheet(), "Notes");
		book.createSheet();
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			String context = reader.getClass().getSimpleName();
			try {
				read(reader);
				fail(context + " expected missing template error.");
			} catch (ReadFileException e) {
				assertTrue(context + " Missing template cause.",
						e.getCause() instanceof ResolvingException);
			}
		}
	}

	// ==================================================================
	// TX-E14 已标记的工作表缺少模板头时抛出异常
	// ==================================================================

	public void testTX_E14_MissingHeadOnMarkedSheetFails() throws Exception {
		add(sheet(book, false), "First");
		Sheet incomplete = sheet(book, false);
		incomplete.getRow(0).getCell(0).removeCellComment();
		assertReadError(incomplete.getSheetName());
	}

	// ==================================================================
	// TX-E15 工作簿读取器按顺序调用扩展方法并跳过指定行
	// ==================================================================

	public void testTX_E15_WorkbookReaderHooks() throws Exception {
		Sheet sheet = sheet(book, false);
		add(sheet, "Ignore");
		add(sheet, "Keep");
		write();
		List<String> steps = new ArrayList<>();
		ExcelReader reader = new ExcelReader() {
			@Override
			protected void resolvingHead(Sheet source) throws ResolvingException {
				steps.add("head");
				super.resolvingHead(source);
			}

			@Override
			protected void resolvingObject(Sheet source) throws ResolvingException {
				steps.add("object");
				super.resolvingObject(source);
			}

			@Override
			protected void resolvingDatas(Sheet source) throws ResolvingException {
				steps.add("data");
				super.resolvingDatas(source);
			}

			@Override
			protected boolean isEmptyRow(Row row) {
				return row.getRowNum() == 3 || super.isEmptyRow(row);
			}
		};
		IBusinessObject[] result = read(reader);
		assertEquals("Workbook reader callback order.", List.of("head", "object", "data"), steps);
		assertEquals("Remaining row count.", 1, result.length);
		assertEquals("Retained row name.", "Keep", ((ExportTemplate) result[0]).getName());
	}

	// ==================================================================
	// TX-E16 流式读取器允许子类在转换前修改单元格
	// ==================================================================

	public void testTX_E16_StreamingReaderHooks() throws Exception {
		add(sheet(book, false), "Original");
		write();
		List<String> steps = new ArrayList<>();
		ExcelReaderEx reader = new ExcelReaderEx() {
			@Override
			protected void resolvingHead(List<Cell> cells) throws ResolvingException {
				steps.add("head");
				super.resolvingHead(cells);
			}

			@Override
			protected void resolvingObject(List<Cell> cells) throws ResolvingException {
				steps.add("object");
				super.resolvingObject(cells);
			}

			@Override
			protected void resolvingProperty(List<Cell> cells) throws ResolvingException {
				steps.add("property");
				super.resolvingProperty(cells);
				assertNotNull("Data area initialized after property binding.", getTemplate().getDatas());
			}

			@Override
			protected void resolvingData(List<Cell> cells) throws ResolvingException {
				steps.add("data");
				cells.get(0).value = "Custom";
				super.resolvingData(cells);
			}
		};
		IBusinessObject[] result = read(reader);
		assertEquals("Streaming reader callback order.", List.of("head", "object", "property", "data"), steps);
		assertEquals("Overridden cell value.", "Custom", ((ExportTemplate) result[0]).getName());
	}

	// ==================================================================
	// TX-E17、TX-E50 后续工作表列顺序变化时按字段绑定读取，字段名忽略大小写
	// ==================================================================

	public void testTX_E17_SheetColumnOrder() throws Exception {
		add(sheet(book, false), "Name1", "Memo1", "12");
		add(sheet(book, true), "Memo2", "Name2", "23.0");
		Sheet third = sheet(book, true);
		Row fields = third.getRow(2);
		fields.getCell(1).removeCellComment();
		header(fields, 1, "Property", "name", String.class);
		add(third, "Memo3", "Name3");
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			String context = reader.getClass().getSimpleName();
			IBusinessObject[] result = read(reader);
			assertEquals(context + " Imported object count.", 3, result.length);
			ExportTemplate second = (ExportTemplate) result[1];
			assertEquals(context + " Reordered name.", "Name2", second.getName());
			assertEquals(context + " Reordered notes.", "Memo2", second.getNotes());
			assertEquals(context + " Width after column remapping.", Integer.valueOf(23), second.getWidth());
			ExportTemplate last = (ExportTemplate) result[2];
			assertEquals(context + " Case-insensitive name.", "Name3", last.getName());
			assertEquals(context + " Reordered notes.", "Memo3", last.getNotes());
		}
	}

	// ==================================================================
	// TX-E18 后续工作表缺少字段绑定时报告表名
	// ==================================================================

	public void testTX_E18_IncompatibleSheet() throws Exception {
		add(sheet(book, false), "Name1");
		Sheet second = sheet(book, false);
		second.getRow(2).getCell(1).removeCellComment();
		add(second, "Name2");
		assertReadError(second.getSheetName());
	}

	// ==================================================================
	// TX-E19 整数列填入小数字符串时报告单元格位置
	// ==================================================================

	public void testTX_E19_FractionalInteger() throws Exception {
		add(sheet(book, false), "Name", "Memo", "1.6");
		assertReadError("C4");
	}

	// ==================================================================
	// TX-E20 整数显示格式不能掩盖底层数值的小数部分
	// ==================================================================

	public void testTX_E20_NumericDisplayDoesNotRoundFractionalInteger() throws Exception {
		Sheet sheet = sheet(book, false);
		Cell number = sheet.createRow(3).createCell(2);
		number.setCellValue(1.6);
		number.setCellStyle(book.createCellStyle());
		number.getCellStyle().setDataFormat(book.createDataFormat().getFormat("0"));
		assertReadError("C4");
	}

	// ==================================================================
	// TX-E21 跨批次解析时保留上一批最后一个主对象的完整明细
	// ==================================================================

	public void testTX_E21_BatchBoundariesKeepDetails() throws Exception {
		Sheet sheet = sheet(book, false);
		for (int index = 1; index < 100; index++) {
			add(sheet, "Parent-" + index);
		}
		add(sheet, "First", null, "10", "A");
		add(sheet, "First", null, "10", "B");
		add(sheet, null, null, null, "B");
		add(sheet, "Second", null, "20", "C");
		add(sheet, "Third");
		write();
		ExcelTransformer transformer = new ExcelTransformer();
		transformer.addInputData(file);
		transformer.transform();
		List<IBusinessObject> items = transformer.getOutputData();
		assertEquals("Total parent count.", 102, items.size());
		ExportTemplate last = (ExportTemplate) items.get(99);
		assertEquals("Last parent in the first batch.", "First", last.getName());
		assertEquals("Details of the last parent in the first batch.", 3, last.getRepetitions().size());
		assertEquals("First parent in the second batch.", "Second", ((ExportTemplate) items.get(100)).getName());
		assertEquals("Last parent in the second batch.", "Third", ((ExportTemplate) items.get(101)).getName());
	}

	// ==================================================================
	// TX-E22 修改模式按框架字段状态更新，初始值和空白均未触发变更
	// ==================================================================

	public void testTX_E22_ModifyUsesFieldStatus() throws Exception {
		Sheet sheet = sheet(book, false);
		sheet.getRow(2).getCell(1).removeCellComment();
		header(sheet.getRow(2), 1, "Property", "ObjectKey", Integer.class);
		add(sheet, "New", "42", "0");
		add(sheet, "Another", "43", "  ");
		add(sheet, "Changed", "44", "25");
		write();
		ExcelTransformer transformer = new ExcelTransformer();
		transformer.setIndividualStatus(true);
		transformer.addInputData(file);
		ModifyUpdater updater = new ModifyUpdater();
		updater.setUniqueKeyMode(false);
		List<Integer> widths = new ArrayList<>();
		transformer.transform();
		for (IBusinessObject item : transformer.getOutputData()) {
			ExportTemplate fresh = (ExportTemplate) item;
			ExportTemplate old = new ExportTemplate();
			old.setObjectKey(fresh.getObjectKey());
			assertEquals(fresh.getObjectKey() == 44, fresh.getField("Width").isDirty());
			old.setWidth(100);
			old.markOld();
			IBusinessObject updated = updater.apply(fresh, org.colorcoding.ibas.bobas.data.ArrayList.create(old));
			assertSame("Updated object identity.", old, updated);
			widths.add(old.getWidth());
		}
		assertEquals("Widths after importing zero, blank and changed values.", List.of(100, 100, 25), widths);
	}

	// ==================================================================
	// TX-E23 明细续行仅填写主键时归入同一主对象
	// ==================================================================

	public void testTX_E23_ParentKeyWithOmittedDescription() throws Exception {
		Sheet sheet = sheet(book, false);
		sheet.getRow(2).getCell(1).removeCellComment();
		header(sheet.getRow(2), 1, "Property", "ObjectKey", Integer.class);
		add(sheet, "First", "42", "10", "A");
		add(sheet, null, "42", null, "B");
		add(sheet, "Second", "43", "10", "C");
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			String context = reader.getClass().getSimpleName();
			IBusinessObject[] result = read(reader);
			assertEquals(context + " Parent count.", 2, result.length);
			assertEquals(context + " First parent detail count.",
					2, ((ExportTemplate) result[0]).getRepetitions().size());
			assertEquals(context + " Second parent detail count.",
					1, ((ExportTemplate) result[1]).getRepetitions().size());
		}
	}

	// ==================================================================
	// TX-E24 读取日期文本、日期时间文本和 Excel 日期序列值
	// ==================================================================

	public void testTX_E24_DateCells() throws Exception {
		Sheet sheet = sheet(book, false);
		sheet.getRow(2).getCell(2).removeCellComment();
		header(sheet.getRow(2), 2, "Property", "CreateDate", DateTime.class);
		add(sheet, "First", null, "2024-02-29");
		add(sheet, "Second", null, "2024/2/29 12:30:00");
		add(sheet, "Third");
		Cell serial = sheet.getRow(5).createCell(2);
		serial.setCellValue(LocalDate.of(2024, 2, 29));
		serial.setCellStyle(book.createCellStyle());
		serial.getCellStyle().setDataFormat(book.createDataFormat().getFormat("dd/mm/yyyy"));
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			String context = reader.getClass().getSimpleName();
			IBusinessObject[] result = read(reader);
			assertEquals(context + " Leap day.",
					"2024-02-29", ((ExportTemplate) result[0]).getCreateDate().toString());
			assertEquals(context + " Date and time.",
					"2024-02-29T12:30:00", ((ExportTemplate) result[1]).getCreateDate().toString());
			assertEquals(context + " Excel date serial.",
					"2024-02-29", ((ExportTemplate) result[2]).getCreateDate().toString());
		}
	}

	// ==================================================================
	// TX-E25 非闰年的二月二十九日应报告单元格位置
	// ==================================================================

	public void testTX_E25_InvalidDate() throws Exception {
		Sheet sheet = sheet(book, false);
		sheet.getRow(2).getCell(2).removeCellComment();
		header(sheet.getRow(2), 2, "Property", "CreateDate", DateTime.class);
		add(sheet, "Invalid date", null, "2025-02-29");
		assertReadError("C4");
	}

	// ==================================================================
	// TX-E26 后续批次解析失败时不返回前面批次的部分结果
	// ==================================================================

	public void testTX_E26_ManyBatchesAndLateError() throws Exception {
		Sheet sheet = sheet(book, false);
		for (int i = 0; i < 1001; i++) {
			add(sheet, "Parent-" + i, null, "1", "A");
			add(sheet, null, null, null, "A");
		}
		add(sheet, "Invalid", null, "invalid");
		write();
		ExcelTransformer importer = new ExcelTransformer();
		importer.addInputData(file);
		try {
			importer.transform();
			fail("Expected invalid integer");
		} catch (TransformException e) {
			assertTrue("Expected C2006 in " + e, e.toString().contains("C2006"));
		}
		try {
			importer.getOutputData();
			fail("A failed import must not publish partial results");
		} catch (TransformException e) {
			assertNotNull("Missing output error message.", e.getMessage());
		}
	}

	// ==================================================================
	// TX-E27 读取布尔值、百分比和长整数字符串
	// ==================================================================

	public void testTX_E27_TypedCellValues() throws Exception {
		Sheet sheet = sheet(book, false);
		Row fields = sheet.getRow(2);
		fields.getCell(0).removeCellComment();
		fields.getCell(1).removeCellComment();
		fields.getCell(2).removeCellComment();
		header(fields, 0, "Property", "Enabled", Boolean.class);
		header(fields, 1, "Property", "Discount", BigDecimal.class);
		header(fields, 2, "Property", "Number", Long.class);
		add(sheet, "false", "12.5%", "9007199254740993");
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			String context = reader.getClass().getSimpleName();
			Template template = new Template();
			reader.setTemplate(template);
			reader.read(file);
			assertEquals(context + " Boolean value.", Boolean.FALSE, template.getDatas().getRow(0)[0].getValue());
			assertEquals(context + " Percentage as a decimal.",
					new BigDecimal("0.125"), template.getDatas().getRow(0)[1].getValue());
			assertEquals(context + " Long integer precision.",
					9007199254740993L, template.getDatas().getRow(0)[2].getValue());
		}
	}

	// ==================================================================
	// TX-E28 布尔列填入无效文本时报告单元格位置
	// ==================================================================

	public void testTX_E28_InvalidBoolean() throws Exception {
		Sheet sheet = sheet(book, false);
		sheet.getRow(2).getCell(2).removeCellComment();
		header(sheet.getRow(2), 2, "Property", "Enabled", Boolean.class);
		add(sheet, "Name", "Memo", "maybe");
		assertReadError("C4");
	}

	/** 两种读取器均应报告出错的工作表或单元格。 */
	private void assertReadError(String location) throws Exception {
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			String context = reader.getClass().getSimpleName();
			try {
				read(reader);
				fail(context + " expected error at " + location);
			} catch (ReadFileException e) {
				assertTrue(context + " " + e, e.toString().contains(location));
			}
		}
	}

	/** 两种读取器在解析对象时均应报告相同的错误信息。 */
	private void assertResolvingError(String... details) throws Exception {
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			String context = reader.getClass().getSimpleName();
			try {
				read(reader);
				fail(context + " expected ResolvingException");
			} catch (ResolvingException e) {
				for (String detail : details) {
					assertTrue(context + " missing " + detail + " in " + e, e.getMessage().contains(detail));
				}
			}
		}
	}

	/** 已批注但没有值的单元格不能取走后一列的原始数值。 */
	private void addCommentedGap(double value) {
		Sheet source = sheet(book, false);
		Row fields = source.getRow(2);
		fields.getCell(1).removeCellComment();
		header(fields, 1, "Property", "Height", Integer.class);
		add(source, "A");
		Row row = source.getRow(3);
		Drawing<?> drawing = source.createDrawingPatriarch();
		Comment note = drawing.createCellComment(drawing.createAnchor(0, 0, 0, 0, 1, 3, 2, 4));
		note.setAuthor("Editor");
		note.setString(book.getCreationHelper().createRichTextString("optional"));
		row.createCell(1).setCellComment(note);
		Cell number = row.createCell(2);
		number.setCellValue(value);
		number.setCellStyle(book.createCellStyle());
		number.getCellStyle().setDataFormat(book.createDataFormat().getFormat("0"));
	}

	public void testTX_E29_CommentOnlyCellStaysEmpty() throws Exception {
		addCommentedGap(123);
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			Template input = new Template();
			reader.setTemplate(input);
			reader.read(file);
			assertNull("Blank cell with a comment.", input.getDatas().getRow(0)[1]);
			assertEquals("Numeric cell after a comment.", Integer.valueOf(123), input.getDatas().getRow(0)[2].getValue());
		}
	}

	public void testTX_E30_CommentBeforeFractionalInteger() throws Exception {
		addCommentedGap(1.6);
		assertReadError("C4");
	}

	public void testTX_E31_InterleavedCollections() throws Exception {
		Sheet source = sheet(book, false);
		header(source.getRow(1), 4, "Object", "ExportTemplate.PageFooters[]", ExportTemplateItem.class);
		header(source.getRow(2), 4, "Property", "ItemID", String.class);
		add(source, "First", null, null, "A", "F1");
		add(source, "First", null, null, "B", "F2");
		add(source, null, null, null, "C");
		add(source, "Second", null, null, null, "F3");
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			IBusinessObject[] result = read(reader);
			assertEquals(2, result.length);
			ExportTemplate first = (ExportTemplate) result[0];
			assertEquals(3, first.getRepetitions().size());
			assertEquals("B", first.getRepetitions().get(1).getItemID());
			assertEquals("C", first.getRepetitions().get(2).getItemID());
			assertEquals(2, first.getPageFooters().size());
			assertEquals("F2", first.getPageFooters().get(1).getItemID());
			ExportTemplate second = (ExportTemplate) result[1];
			assertEquals("Second", second.getName());
			assertTrue(second.getRepetitions().isEmpty());
			assertEquals("F3", second.getPageFooters().get(0).getItemID());
		}
	}

	public void testTX_E32_OrphanDetailOnNextSheet() throws Exception {
		add(sheet(book, false), "A", null, null, "Line1");
		Sheet next = sheet(book, false);
		add(next, null, null, null, "Line2");
		assertReadError(next.getSheetName() + "!D4");
	}

	public void testTX_E33_Date1904() throws Exception {
		book.getCTWorkbook().getWorkbookPr().setDate1904(true);
		Sheet source = sheet(book, false);
		source.getRow(2).getCell(2).removeCellComment();
		header(source.getRow(2), 2, "Property", "CreateDate", DateTime.class);
		add(source, "A");
		Cell serial = source.getRow(3).createCell(2);
		serial.setCellValue(43889.5);
		serial.setCellStyle(book.createCellStyle());
		serial.getCellStyle().setDataFormat(book.createDataFormat().getFormat("yyyy-mm-dd"));
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			ExportTemplate item = (ExportTemplate) read(reader)[0];
			assertEquals("2024-02-29T12:00:00", item.getCreateDate().toString());
		}
	}

	public void testTX_E34_FormulaErrorInTextField() throws Exception {
		Sheet source = sheet(book, false);
		add(source, "A");
		Cell cell = source.getRow(3).createCell(1);
		cell.setCellFormula("1/0");
		book.getCreationHelper().createFormulaEvaluator().evaluateFormulaCell(cell);
		assertReadError(source.getSheetName() + "!B4");
	}

	public void testTX_E35_LiteralErrorText() throws Exception {
		Sheet source = sheet(book, false);
		add(source, "A", "ERROR:#DIV/0!");
		source.getRow(3).createCell(6).setCellErrorValue(FormulaError.DIV0.getCode());
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			assertEquals("ERROR:#DIV/0!", ((ExportTemplate) read(reader)[0]).getNotes());
		}
	}

	public void testTX_E36_SameNameAcrossSheets() throws Exception {
		add(sheet(book, false), "A", null, null, "Line1");
		add(sheet(book, true), null, "A", null, "Line2");
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			IBusinessObject[] items = read(reader);
			assertEquals(2, items.length);
			assertEquals("Line1", ((ExportTemplate) items[0]).getRepetitions().get(0).getItemID());
			assertEquals("Line2", ((ExportTemplate) items[1]).getRepetitions().get(0).getItemID());
		}
	}

	public void testTX_E37_OrphanDetailOnFirstSheet() throws Exception {
		Sheet source = sheet(book, false);
		add(source, null, null, null, "Line1");
		assertReadError(source.getSheetName() + "!D4");
	}

	/** 模拟每张表仅能容纳三个数据行。 */
	private Template smallSheets() {
		Template template = new Template();
		template.setWriter(new ExcelWriter() {
			@Override
			protected int getMaxRowIndex() {
				return getTemplate().getDatas().getStartingRow() + 2;
			}
		});
		return template;
	}

	public void testTX_E38_KeepDetailsOnSameSheet() throws Exception {
		Template output = smallSheets();
		for (int count : new int[] { 1, 2 }) {
			ExportTemplate item = buildExportTemplate(count);
			item.setName("Parent-" + count);
			item.markOld();
			output.resolving(item);
		}
		output.write(file);
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			IBusinessObject[] items = read(reader);
			assertEquals(2, items.length);
			assertEquals(1, ((ExportTemplate) items[0]).getRepetitions().size());
			assertEquals(2, ((ExportTemplate) items[1]).getRepetitions().size());
			assertEquals("Parent-2", ((ExportTemplate) items[1]).getName());
		}
	}

	public void testTX_E39_TooManyDetailsForOneSheet() throws Exception {
		Template output = smallSheets();
		ExportTemplate item = buildExportTemplate(3);
		item.markOld();
		output.resolving(item);
		try {
			output.write(file);
			fail("A single object cannot span multiple sheets.");
		} catch (WriteFileException e) {
			assertTrue(e.getMessage(), e.getMessage().contains("4") && e.getMessage().contains("3"));
		}
	}

	public void testTX_E40_ModifyDetailUsesFieldStatus() throws Exception {
		Sheet source = sheet(book, false);
		Row fields = source.getRow(2);
		fields.getCell(1).removeCellComment();
		header(fields, 1, "Property", "ObjectKey", Integer.class);
		header(fields, 4, "Property", "ObjectKey", Integer.class);
		header(fields, 5, "Property", "LineId", Integer.class);
		header(fields, 6, "Property", "ItemWidth", Integer.class);
		header(fields, 7, "Property", "ItemVisible", emYesNo.class);
		add(source, "Parent", "42", null, "A", "42", "1", "0", "NO");
		add(source, null, null, null, "B", "42", "2", null);
		write();
		ExcelTransformer transformer = new ExcelTransformer();
		transformer.setIndividualStatus(true);
		transformer.addInputData(file);
		transformer.transform();
		ExportTemplate old = new ExportTemplate();
		old.setObjectKey(42);
		for (int id = 1; id <= 2; id++) {
			IExportTemplateItem line = old.getRepetitions().create();
			line.setObjectKey(42);
			line.setLineId(id);
			line.setItemWidth(100);
			line.setItemVisible(emYesNo.YES);
		}
		ModifyUpdater updater = new ModifyUpdater();
		updater.setUniqueKeyMode(false);
		updater.apply(transformer.getOutputData().get(0), org.colorcoding.ibas.bobas.data.ArrayList.create(old));
		assertEquals(2, old.getRepetitions().size());
		assertEquals(Integer.valueOf(100), old.getRepetitions().get(0).getItemWidth());
		assertEquals(Integer.valueOf(100), old.getRepetitions().get(1).getItemWidth());
		assertEquals(emYesNo.NO, old.getRepetitions().get(0).getItemVisible());
		assertEquals(emYesNo.YES, old.getRepetitions().get(1).getItemVisible());
	}

	public void testTX_E41_UnrecognizedDetailFields() throws Exception {
		Sheet source = sheet(book, false);
		source.getRow(2).getCell(3).removeCellComment();
		header(source.getRow(2), 3, "Property", "MissingField", String.class);
		add(source, "Parent", null, null, "A");
		assertResolvingError("ExportTemplate.Repetitions[]");
	}

	public void testTX_E42_DecimalParentIgnoresScale() throws Exception {
		Sheet source = sheet(book, false);
		source.getRow(2).getCell(2).removeCellComment();
		header(source.getRow(2), 2, "Property", "Amount", BigDecimal.class);
		// 避开框架缓存的 0 到 10，使文本和数值保留不同的小数位数。
		add(source, "P", null, "12.00", "A");
		add(source, "P", null, null, "B");
		Cell amount = source.getRow(4).createCell(2);
		amount.setCellValue(12);
		amount.setCellStyle(book.createCellStyle());
		amount.getCellStyle().setDataFormat(book.createDataFormat().getFormat("0.00"));
		add(source, "P", null, "12.01", "C");
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			Template template = new Template();
			reader.setTemplate(template);
			reader.read(file);
			assertEquals(5, template.getDatas().getRows().size());
			assertEquals(new BigDecimal("12.00"), template.getDatas().getRow(0)[2].getValue());
			assertEquals("A", template.getDatas().getRow(1)[3].getValue());
			assertEquals("B", template.getDatas().getRow(2)[3].getValue());
			assertEquals(new BigDecimal("12.01"), template.getDatas().getRow(3)[2].getValue());
		}
	}

	public void testTX_E43_MissingObjectBinding() throws Exception {
		Sheet source = sheet(book, false);
		source.getRow(1).getCell(3).removeCellComment();
		add(source, "P", null, null, "A");
		assertReadError(source.getSheetName() + "!D2");
	}

	public void testTX_E44_MissingPropertyBinding() throws Exception {
		Sheet source = sheet(book, false);
		source.getRow(2).getCell(3).removeCellComment();
		header(source.getRow(2), 4, "Property", "ItemWidth", Integer.class);
		add(source, "P", null, null, "A", "10");
		assertReadError(source.getSheetName() + "!D4");
	}

	public void testTX_E45_UnknownPopulatedFieldOnReorderedSheet() throws Exception {
		Sheet first = sheet(book, false);
		Sheet second = sheet(book, true);
		for (Sheet source : new Sheet[] { first, second }) {
			int column = source == first ? 1 : 0;
			source.getRow(2).getCell(column).removeCellComment();
			header(source.getRow(2), column, "Property", "RetiredField", String.class);
		}
		add(first, "Valid");
		add(second, "Lost", "P");
		assertResolvingError(second.getSheetName() + "!A4", "RetiredField");
	}

	public void testTX_E46_StringDisplayAndQuotes() throws Exception {
		Sheet source = sheet(book, false);
		add(source, null, "\"Memo\"");
		Cell code = source.getRow(3).createCell(0);
		code.setCellValue(123);
		code.setCellStyle(book.createCellStyle());
		code.getCellStyle().setDataFormat(book.createDataFormat().getFormat("000000"));
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			ExportTemplate first = (ExportTemplate) read(reader)[0];
			assertEquals("000123", first.getName());
			assertEquals("\"Memo\"", first.getNotes());
		}
	}

	public void testTX_E47_ModifyDefaultAndSystemFields() throws Exception {
		Sheet source = sheet(book, false);
		Row fields = source.getRow(2);
		fields.getCell(1).removeCellComment();
		fields.getCell(2).removeCellComment();
		header(fields, 1, "Property", "ObjectKey", Integer.class);
		header(fields, 2, "Property", "Activated", emYesNo.class);
		fields.getCell(0).removeCellComment();
		header(fields, 0, "Property", "LogInst", Integer.class);
		add(source, "3", "42", "YES");
		add(source, null, "43", null);
		write();
		ExcelTransformer transformer = new ExcelTransformer();
		transformer.setIndividualStatus(true);
		transformer.addInputData(file);
		transformer.transform();
		ModifyUpdater updater = new ModifyUpdater();
		updater.setUniqueKeyMode(false);
		assertEquals(2, transformer.getOutputData().size());
		for (IBusinessObject item : transformer.getOutputData()) {
			ExportTemplate fresh = (ExportTemplate) item;
			ExportTemplate old = new ExportTemplate();
			old.setObjectKey(fresh.getObjectKey());
			old.setActivated(emYesNo.NO);
			old.setLogInst(9);
			old.setDataOwner(999);
			old.setOrganization("ORG");
			old.markOld();
			updater.apply(fresh, org.colorcoding.ibas.bobas.data.ArrayList.create(old));
			assertFalse(fresh.getField("Activated").isDirty());
			assertEquals(emYesNo.NO, old.getActivated());
			assertEquals(Integer.valueOf(9), old.getLogInst());
			assertEquals(Integer.valueOf(999), old.getDataOwner());
			assertEquals("ORG", old.getOrganization());
		}
	}

	public void testTX_E48_BlankLineIdDoesNotOverwriteFirstDetail() throws Exception {
		Sheet source = sheet(book, false);
		Row fields = source.getRow(2);
		fields.getCell(1).removeCellComment();
		header(fields, 1, "Property", "ObjectKey", Integer.class);
		header(fields, 4, "Property", "LineId", Integer.class);
		header(fields, 5, "Property", "ItemWidth", Integer.class);
		add(source, "Parent", "42", null, "B", null, "25");
		add(source, "Parent2", "43", null, "B", "2", "25");
		write();
		ExcelTransformer transformer = new ExcelTransformer();
		transformer.setIndividualStatus(true);
		transformer.addInputData(file);
		transformer.transform();
		ModifyUpdater updater = new ModifyUpdater();
		updater.setUniqueKeyMode(false);
		assertEquals(2, transformer.getOutputData().size());
		for (IBusinessObject data : transformer.getOutputData()) {
			ExportTemplate old = new ExportTemplate();
			old.setObjectKey(((ExportTemplate) data).getObjectKey());
			for (String id : List.of("A", "B")) {
				IExportTemplateItem line = old.getRepetitions().create();
				line.setItemID(id);
				line.setItemWidth(100);
			}
			boolean missing = old.getObjectKey() == 42;
			try {
				updater.apply(data, org.colorcoding.ibas.bobas.data.ArrayList.create(old));
				assertFalse("Missing LineId must stop the update.", missing);
			} catch (BasRuntimeException e) {
				assertTrue(missing);
				assertTrue(e.getMessage(), e.getMessage().contains("LineId"));
			}
			assertEquals(2, old.getRepetitions().size());
			assertEquals("A", old.getRepetitions().get(0).getItemID());
			assertEquals(Integer.valueOf(100), old.getRepetitions().get(0).getItemWidth());
			assertEquals(Integer.valueOf(missing ? 100 : 25), old.getRepetitions().get(1).getItemWidth());
		}
	}

	public void testTX_E49_DuplicateFieldIgnoringCase() throws Exception {
		Sheet source = sheet(book, false);
		Row fields = source.getRow(2);
		fields.getCell(1).removeCellComment();
		header(fields, 1, "Property", "name", String.class);
		add(source, "A", "B");
		assertReadError("name");
	}

	public void testTX_E51_UnlabeledGapWithData() throws Exception {
		Sheet source = sheet(book, false);
		Cell gap = source.getRow(2).getCell(1);
		gap.removeCellComment();
		gap.setBlank();
		add(source, "A", "Lost", "5");
		assertReadError(source.getSheetName() + "!B4");
	}

	public void testTX_E52_TrailingHelperColumn() throws Exception {
		Sheet source = sheet(book, false);
		source.getRow(1).createCell(4).setCellValue("辅助");
		source.getRow(2).createCell(4).setCellValue("校验说明");
		add(source, "A", null, "5", "X", "OK");
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			ExportTemplate item = (ExportTemplate) read(reader)[0];
			assertEquals("A", item.getName());
			assertEquals("X", item.getRepetitions().get(0).getItemID());
		}
	}

	public void testTX_E53_IncompatibleFieldType() throws Exception {
		Sheet source = sheet(book, false);
		Row fields = source.getRow(2);
		fields.getCell(2).removeCellComment();
		header(fields, 2, "Property", "Width", String.class);
		add(source, "A", null, "10");
		assertResolvingError(source.getSheetName() + "!C4", "Integer");
	}

	public void testTX_E54_ChangedCommentAuthor() throws Exception {
		Sheet source = sheet(book, false);
		for (Row row : source) {
			for (Cell cell : row) {
				cell.getCellComment().setAuthor("Other");
			}
		}
		add(source, "First");
		add(sheet(book, false), "Second");
		write();
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			IBusinessObject[] result = read(reader);
			assertEquals(2, result.length);
			assertEquals("First", ((ExportTemplate) result[0]).getName());
			assertEquals("Second", ((ExportTemplate) result[1]).getName());
		}
	}

	public void testTX_E55_WrongDetailParent() throws Exception {
		Sheet source = sheet(book, false);
		Row fields = source.getRow(2);
		fields.getCell(1).removeCellComment();
		header(fields, 1, "Property", "ObjectKey", Integer.class);
		header(fields, 4, "Property", "ObjectKey", Integer.class);
		header(fields, 5, "Property", "LineId", Integer.class);
		add(source, "Parent", "42", null, "B", "99", "1");
		write();
		ExcelTransformer transformer = new ExcelTransformer();
		transformer.setIndividualStatus(true);
		transformer.addInputData(file);
		transformer.transform();
		ModifyUpdater updater = new ModifyUpdater();
		updater.setUniqueKeyMode(false);
		ExportTemplate old = new ExportTemplate();
		old.setObjectKey(42);
		old.getRepetitions().create().setItemID("A");
		try {
			updater.apply(transformer.getOutputData().get(0), org.colorcoding.ibas.bobas.data.ArrayList.create(old));
			fail("Wrong parent key.");
		} catch (BasRuntimeException e) {
			assertTrue(e.getMessage(), e.getMessage().contains("LineId"));
		}
		assertEquals("A", old.getRepetitions().get(0).getItemID());
	}

	public void testTX_E56_InvalidDecimalDoesNotBecomeZero() throws Exception {
		Sheet source = sheet(book, false);
		source.getRow(2).getCell(2).removeCellComment();
		header(source.getRow(2), 2, "Property", "Amount", BigDecimal.class);
		add(source, "P", null, "invalid");
		assertReadError(source.getSheetName() + "!C4");
	}
}
