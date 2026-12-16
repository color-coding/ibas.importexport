package org.colorcoding.ibas.importexport.html;

import static org.junit.Assert.assertThrows;

import java.io.File;
import java.io.StringWriter;
import java.nio.file.Files;
import java.util.List;

import org.junit.rules.TemporaryFolder;

import org.colorcoding.ibas.importexport.bo.exporttemplate.ExportTemplate;
import org.colorcoding.ibas.importexport.bo.exporttemplate.IExportTemplateItem;
import org.colorcoding.ibas.importexport.transformer.TransformException;
import org.colorcoding.ibas.importexport.transformer.TransformerHtml;

/**
 * HTML 转换者 测试。
 *
 * <p>覆盖：TH-T01 ~ TH-T06</p>
 * <p>核心：{@link TransformerHtml} 的模板渲染、数据填充、分页计算</p>
 */
public class TestTransformerHtml extends AbstractHtmlTestCase {

	private final TemporaryFolder folder = TemporaryFolder.builder().assureDeletion().build();

	@Override
	protected void setUp() throws Exception {
		folder.create();
	}

	@Override
	protected void tearDown() {
		folder.delete();
	}

	private String renderHtml(ExportTemplate template, String json) throws Exception {
		TransformerHtml transformer = new TransformerHtml();
		transformer.setExportTemplate(template);
		transformer.addInputData(buildJsonStream(json));
		transformer.setWorkFolder(folder.getRoot().getPath());
		transformer.transform();

		List<File> output = transformer.getOutputData();
		assertEquals("Output file count.", 1, output.size());
		File file = output.get(0);
		assertTrue(file.isFile());
		assertTrue(file.getName().endsWith(".html"));
		assertTrue(file.length() > 0);
		return Files.readString(file.toPath());
	}

	/** TH-T01、TH-T02 验证生成的 HTML 文件及其数据内容。 */
	public void testTH_T01_HtmlContainsDataValues() throws Exception {
		ExportTemplate template = buildMinimalTemplate(30);
		addRepetitionItem(template, "col_name", "$[0].Items[].Name", 50, 0, 200, 30);
		String json = "[{\"Items\":[{\"Name\":\"AliceZhang\"},{\"Name\":\"BobLi\"}]}]";
		String content = renderHtml(template, json);
		assertTrue("HTML contains 'AliceZhang'.", content.contains("AliceZhang"));
		assertTrue("HTML contains 'BobLi'.", content.contains("BobLi"));
		assertTrue("HTML has <html> tag.", content.contains("<html>"));
		assertTrue("HTML has </html> tag.", content.contains("</html>"));
	}

	// ==================================================================
	// TH-T03: 分页计算--数据超出单页时生成多页
	// ==================================================================

	public void testTH_T03_MultiPagePagination() throws Exception {
		// 重复区高度 100px，页面可用高度 = 842 - 50 - 50 = 742
		// 每页可容纳 742 / 100 = 7 条数据
		// 10 条数据需要 2 页
		ExportTemplate template = buildMinimalTemplate(100);
		addRepetitionItem(template, "col_name", "$[0].Items[].Name", 50, 0, 200, 100);

		StringBuilder json = new StringBuilder("[{\"Items\":[");
		for (int i = 0; i < 10; i++) {
			if (i > 0) {
				json.append(",");
			}
			json.append(String.format("{\"Name\":\"Item%d\"}", i));
		}
		json.append("]}]");
		String content = renderHtml(template, json.toString());
		// 至少包含 2 个页 div
		int pageDivCount = countOccurrences(content, "id=\"page_");
		assertTrue("At least 2 page divs.", pageDivCount >= 2);
		// 包含全部 10 条数据
		for (int i = 0; i < 10; i++) {
			assertTrue("HTML contains Item" + i, content.contains("Item" + i));
		}
	}

	// ==================================================================
	// TH-T04: 无模板时抛异常
	// ==================================================================

	public void testTH_T04_NoTemplate_Throws() throws Exception {
		TransformerHtml transformer = new TransformerHtml();
		transformer.addInputData(buildJsonStream("[]"));
		transformer.setWorkFolder(folder.getRoot().getPath());
		assertThrows(TransformException.class, transformer::transform);
	}

	/** 统计子串出现次数 */
	private int countOccurrences(String content, String substring) {
		int count = 0;
		int idx = 0;
		while ((idx = content.indexOf(substring, idx)) >= 0) {
			count++;
			idx += substring.length();
		}
		return count;
	}

	public void testTH_T05_EscapeHtml() throws Exception {
		ExportTemplate template = buildMinimalTemplate(30);
		template.setName("A & B <test>");
		addRepetitionItem(template, "col\"1", "$[0].Items[].Name", 50, 0, 200, 30);
		String content = renderHtml(template, "[{\"Items\":[{\"Name\":\"甲 & <乙> 'C'\"}]}]");
		assertTrue(content.contains("<title>A &amp; B &lt;test&gt;</title>"));
		assertTrue(content.contains("id=\"col&quot;1\""));
		assertTrue(content.contains("甲 &amp; &lt;乙&gt; &#39;C&#39;"));
	}

	public void testTH_T06_PdfSource() throws Exception {
		IExportTemplateItem item = buildMinimalTemplate(30).getRepetitions().create();
		item.setItemType(TransformerHtml.DISPLAY_ELEMENT_PDF);
		class PdfRenderer extends TransformerHtml {
			String render(String source) throws Exception {
				item.setItemString(source);
				StringWriter writer = new StringWriter();
				drawElement(writer, item);
				return writer.toString();
			}
		}
		PdfRenderer renderer = new PdfRenderer();
		assertTrue(renderer.render("docs/a.pdf").contains("src=\"docs/a.pdf#view="));
		assertTrue(renderer.render("https://example.org/a.pdf?a=1&b=2").contains("a=1&amp;b=2"));
		assertTrue(renderer.render("data:application/pdf;base64,JVBERg==").contains("src=\"data:application/pdf;"));
		for (String source : List.of("file:///tmp/a.pdf", "//other.example/a.pdf", "data:text/html,invalid",
				"javascript:void(0)", "https://user@example.org/a.pdf")) {
			assertTrue(renderer.render(source).contains("src=\"\""));
		}
	}
}
