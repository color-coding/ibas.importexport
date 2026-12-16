package org.colorcoding.ibas.importexport.test.transformer;

import static org.junit.Assert.assertThrows;

import org.colorcoding.ibas.importexport.transformer.ITransformer;
import org.colorcoding.ibas.importexport.transformer.JsonTransformer;
import org.colorcoding.ibas.importexport.transformer.TransformException;
import org.colorcoding.ibas.importexport.transformer.TransformerFactory;
import org.colorcoding.ibas.importexport.transformer.TransformerInfo;
import org.colorcoding.ibas.importexport.transformer.XmlTransformer;

/**
 * 转换者工厂 测试。
 *
 * <p>覆盖：TF-T30 ~ TF-T33</p>
 * <p>核心：{@link TransformerFactory} 按签名创建转换者、未知签名异常</p>
 */
public class TestTransformerFactory extends AbstractTransformerTestCase {

	private void assertTransformer(Class<?> type) throws TransformException {
		TransformerInfo info = type.getAnnotation(TransformerInfo.class);
		assertNotNull("Missing TransformerInfo on " + type.getName(), info);
		ITransformer<?, ?> transformer = TransformerFactory.create().create(info.name());
		assertTrue(info.name(), type.isInstance(transformer));
	}

	public void testTF_T30_CreateJsonTransformer() throws TransformException {
		assertTransformer(JsonTransformer.class);
	}

	public void testTF_T31_CreateXmlTransformer() throws TransformException {
		assertTransformer(XmlTransformer.class);
	}

	public void testTF_T32_CreateNullSign_Throws() {
		assertThrows(TransformException.class, () -> TransformerFactory.create().create(null));
	}

	public void testTF_T33_CreateUnknownSign_Throws() {
		assertThrows(TransformException.class, () -> TransformerFactory.create().create("NOT_EXIST_TRANSFORMER"));
	}
}
