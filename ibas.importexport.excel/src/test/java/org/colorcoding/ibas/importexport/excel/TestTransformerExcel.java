package org.colorcoding.ibas.importexport.excel;

import static org.junit.Assert.assertThrows;

import java.io.File;
import java.util.List;

import org.junit.rules.TemporaryFolder;

import org.colorcoding.ibas.bobas.bo.IBusinessObject;
import org.colorcoding.ibas.bobas.data.emYesNo;
import org.colorcoding.ibas.importexport.bo.exporttemplate.ExportTemplate;
import org.colorcoding.ibas.importexport.bo.exporttemplate.IExportTemplate;
import org.colorcoding.ibas.importexport.transformer.ExcelTransformer;
import org.colorcoding.ibas.importexport.transformer.TransformException;
import org.colorcoding.ibas.importexport.transformer.TransformerExcel;
import org.colorcoding.ibas.importexport.transformer.template.Cell;
import org.colorcoding.ibas.importexport.transformer.template.ExcelReader;
import org.colorcoding.ibas.importexport.transformer.template.ExcelReaderEx;
import org.colorcoding.ibas.importexport.transformer.template.FileReader;
import org.colorcoding.ibas.importexport.transformer.template.Template;

/**
 * Excel 转换者 测试。
 *
 * <p>覆盖：TX-E01 ~ TX-E06</p>
 * <p>核心：{@link TransformerExcel}（BO->Excel）与 {@link ExcelTransformer}（Excel->BO）的导出、导入、往返</p>
 */
public class TestTransformerExcel extends AbstractExcelTestCase {

	private final TransformerExcel exporter = new TransformerExcel();
	private final TemporaryFolder folder = TemporaryFolder.builder().assureDeletion().build();

	@Override
	protected void setUp() throws Exception {
		registerBONamespaces();
		folder.create();
		exporter.setWorkFolder(folder.getRoot().getPath());
	}

	@Override
	protected void tearDown() {
		folder.delete();
	}

	private List<IBusinessObject> readExport() throws TransformException {
		List<File> output = exporter.getOutputData();
		assertEquals("Output file count.", 1, output.size());
		assertExcelFile("Exported workbook.", output.get(0));
		ExcelTransformer importer = new ExcelTransformer();
		importer.addInputData(output.get(0));
		importer.transform();
		return importer.getOutputData();
	}

	/** TX-E01、TX-E02、TX-E04 验证单个对象导出后表头和明细的往返结果。 */
	public void testTX_E01_RoundTripWithChildren() throws Exception {
		ExportTemplate template = buildExportTemplate(3);
		template.setName("RoundTrip-Test");
		for (int i = 0; i < template.getRepetitions().size(); i++) {
			template.getRepetitions().get(i).setItemID("RT-" + i);
		}
		exporter.addInputData(template);
		exporter.transform();

		List<IBusinessObject> imported = readExport();
		assertEquals(1, imported.size());
		assertTrue(imported.get(0) instanceof ExportTemplate);
		IExportTemplate result = (IExportTemplate) imported.get(0);
		assertEquals("RoundTrip-Test", result.getName());
		assertEquals(emYesNo.YES, result.getActivated());
		assertEquals(3, result.getRepetitions().size());
		for (int i = 0; i < result.getRepetitions().size(); i++) {
			assertEquals("RT-" + i, result.getRepetitions().get(i).getItemID());
		}
	}

	/** TX-E03 多次转换后输出一个工作簿，检查各批次的顺序和内容。 */
	public void testTX_E03_BatchExport() throws Exception {
		final int batchSize = 2;
		final int batches = 3;
		for (int batch = 0; batch < batches; batch++) {
			for (int i = 0; i < batchSize; i++) {
				int seq = batch * batchSize + i;
				ExportTemplate template = buildExportTemplate(1);
				template.setName("Template-" + seq);
				template.getRepetitions().get(0).setItemID("T" + seq);
				exporter.addInputData(template);
			}
			exporter.transform();
		}

		List<IBusinessObject> imported = readExport();
		assertEquals(batchSize * batches, imported.size());
		for (int i = 0; i < imported.size(); i++) {
			IExportTemplate result = (IExportTemplate) imported.get(i);
			assertEquals("Template-" + i, result.getName());
			assertEquals("T" + i, result.getRepetitions().get(0).getItemID());
		}
	}

	public void testTX_E05_EmptyInput_NoOutput() throws Exception {
		exporter.transform();
		assertThrows(TransformException.class, exporter::getOutputData);
	}

	/** 两种读取方式都应在类型转换和对象赋值前清理单元格文本。 */
	public void testTX_E06_CleanImportedCellValues() throws Exception {
		ExportTemplate source = buildExportTemplate(1);
		source.setName(" \t\uFEFF\u00A0测试  模\u200B板\u3000\n");
		source.setNotes("\u200E第一行\n第二行\u200F");
		source.getRepetitions().get(0).setItemID("\u3000A\u2060B\u00A0");
		Template output = new Template();
		output.resolving(source);
		for (Cell cell : output.getDatas().getRow(0)) {
			if (cell != null && "Activated".equals(cell.getParent().getName())) {
				cell.setValue("\u00A0" + emYesNo.YES + "\u200B");
			}
		}
		File file = folder.newFile("import-cells.xlsx");
		output.write(file);
		for (FileReader reader : new FileReader[] { new ExcelReaderEx(), new ExcelReader() }) {
			Template input = new Template();
			reader.setTemplate(input);
			reader.read(file);
			IBusinessObject[] imported = input.resolving();
			assertEquals(1, imported.length);
			IExportTemplate result = (IExportTemplate) imported[0];
			assertEquals("测试  模板", result.getName());
			assertEquals("第一行\n第二行", result.getNotes());
			assertEquals(emYesNo.YES, result.getActivated());
			assertEquals("AB", result.getRepetitions().get(0).getItemID());
		}
	}
}
