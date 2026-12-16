package org.colorcoding.ibas.importexport.test.transformer;

import static org.junit.Assert.assertThrows;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.List;

import org.junit.rules.TemporaryFolder;

import org.colorcoding.ibas.bobas.bo.IBusinessObject;
import org.colorcoding.ibas.bobas.data.ArrayList;
import org.colorcoding.ibas.bobas.serialization.ISerializer;
import org.colorcoding.ibas.bobas.serialization.SerializationFactory;
import org.colorcoding.ibas.importexport.MyConfiguration;
import org.colorcoding.ibas.importexport.bo.exporttemplate.ExportTemplate;
import org.colorcoding.ibas.importexport.bo.exporttemplate.ExportTemplateItem;
import org.colorcoding.ibas.importexport.transformer.FileTransformerSerialization;
import org.colorcoding.ibas.importexport.transformer.JsonTransformer;
import org.colorcoding.ibas.importexport.transformer.TransformException;
import org.colorcoding.ibas.importexport.transformer.XmlTransformer;

/**
 * 文件转换者 测试。
 *
 * <p>覆盖：TF-T10 ~ TF-T15</p>
 * <p>核心：{@link JsonTransformer} / {@link XmlTransformer} 的文件→BO 往返转换</p>
 */
public class TestFileTransformer extends AbstractTransformerTestCase {

	private final TemporaryFolder folder = TemporaryFolder.builder().assureDeletion().build();

	@Override
	protected void setUp() throws Exception {
		registerBONamespaces();
		folder.create();
	}

	@Override
	protected void tearDown() {
		folder.delete();
	}

	private File serializeToFile(Object data, String type, Class<?>... knownTypes) throws IOException {
		File file = folder.newFile("input." + type);
		ISerializer serializer = SerializationFactory.createManager().create(type);
		try (OutputStream output = Files.newOutputStream(file.toPath())) {
			serializer.serialize(data, output, knownTypes);
		}
		assertTrue("Empty " + type + " file.", file.length() > 0);
		return file;
	}

	private List<IBusinessObject> transform(FileTransformerSerialization transformer, File file) throws TransformException {
		transformer.addKnownType(ExportTemplate.class);
		transformer.addKnownType(ExportTemplateItem.class);
		transformer.addInputData(file);
		transformer.transform();
		return transformer.getOutputData();
	}

	private void assertSingleTemplate(List<IBusinessObject> output) {
		assertEquals(1, output.size());
		assertTrue(output.get(0) instanceof ExportTemplate);
		ExportTemplate result = (ExportTemplate) output.get(0);
		assertEquals(ExportTemplate.BUSINESS_OBJECT_CODE, result.getBOCode());
		assertEquals(TEMPLATE_ITEM_COUNT, result.getRepetitions().size());
	}

	public void testTF_T10_JsonSingleRoundTrip() throws Exception {
		File file = serializeToFile(buildExportTemplate(), JsonTransformer.TYPE_NAME);
		assertSingleTemplate(transform(new JsonTransformer(), file));
	}

	public void testTF_T11_JsonArrayRoundTrip() throws Exception {
		ArrayList<ExportTemplate> list = new ArrayList<>();
		list.add(buildExportTemplate());
		list.add(buildExportTemplate());
		File file = serializeToFile(list, JsonTransformer.TYPE_NAME, ExportTemplate.class, ExportTemplateItem.class);
		assertEquals(2, transform(new JsonTransformer(), file).size());
	}

	public void testTF_T12_XmlSingleRoundTrip() throws Exception {
		File file = serializeToFile(buildExportTemplate(), XmlTransformer.TYPE_NAME);
		assertSingleTemplate(transform(new XmlTransformer(), file));
	}

	public void testTF_T13_XmlArrayListRootRecognized() throws Exception {
		// 手动构造 ArrayList 根元素 XML（ExportTemplate 使用 bo 命名空间）
		String resolvedBOCode = MyConfiguration.applyVariables(ExportTemplate.BUSINESS_OBJECT_CODE);
		String xmlContent = String.format(
				"<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
						+ "<ArrayList xmlns=\"%s\" xmlns:ns2=\"%s\">"
						+ "<ns2:ExportTemplate><ObjectCode>%s</ObjectCode></ns2:ExportTemplate>"
						+ "<ns2:ExportTemplate><ObjectCode>%s</ObjectCode></ns2:ExportTemplate>"
						+ "</ArrayList>",
				org.colorcoding.ibas.bobas.MyConfiguration.NAMESPACE_BOBAS_DATA, MyConfiguration.NAMESPACE_BO,
				resolvedBOCode, resolvedBOCode);
		File file = folder.newFile("input.xml");
		Files.writeString(file.toPath(), xmlContent);

		XmlTransformer transformer = new XmlTransformer();
		assertTrue(transformer.getKnownTypes().isEmpty());
		transformer.addInputData(file);

		// 验证 getKnownTypes 识别 ArrayList 根元素并发现 ExportTemplate 类型
		List<Class<?>> knownTypes = transformer.getKnownTypes();
		assertTrue("KnownTypes contains ArrayList (root element).",
				knownTypes.contains(ArrayList.class));
		assertTrue("KnownTypes contains ExportTemplate (from ObjectCode).",
				knownTypes.contains(ExportTemplate.class));
	}

	public void testTF_T14_EmptyInput_NoOutput() throws Exception {
		JsonTransformer transformer = new JsonTransformer();
		transformer.transform();
		assertThrows(TransformException.class, transformer::getOutputData);
	}

	public void testTF_T15_KnownTypesAutoDiscovered() throws Exception {
		File file = serializeToFile(buildExportTemplate(), JsonTransformer.TYPE_NAME);
		JsonTransformer transformer = new JsonTransformer();
		transformer.addInputData(file);
		assertTrue(transformer.getKnownTypes().contains(ExportTemplate.class));
	}
}
