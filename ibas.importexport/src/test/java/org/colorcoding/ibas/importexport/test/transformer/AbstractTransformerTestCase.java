package org.colorcoding.ibas.importexport.test.transformer;

import java.math.BigDecimal;

import org.colorcoding.ibas.bobas.bo.BOFactory;
import org.colorcoding.ibas.bobas.common.DateTimes;
import org.colorcoding.ibas.bobas.common.Decimals;
import org.colorcoding.ibas.bobas.configuration.Configuration;
import org.colorcoding.ibas.importexport.MyConfiguration;
import org.colorcoding.ibas.importexport.bo.exporttemplate.ExportTemplate;
import org.colorcoding.ibas.importexport.bo.exporttemplate.IExportTemplateItem;
import org.colorcoding.ibas.importexport.transformer.JsonTransformer;
import org.colorcoding.ibas.importexport.transformer.XmlTransformer;

import junit.framework.TestCase;

/** 转换者测试的业务对象构造和公共断言。 */
public abstract class AbstractTransformerTestCase extends TestCase {

	/** 模板重复区行数（测试数据固定值） */
	protected static final int TEMPLATE_ITEM_COUNT = 3;

	static {
		// 注册转换者工厂配置，使 TransformerFactory 可发现 JsonTransformer / XmlTransformer
		Configuration.addConfigValue(MyConfiguration.CONFIG_ITEM_TRANSFORMER_FACTORY, String.format("%s;%s",
				JsonTransformer.class.getSimpleName(), XmlTransformer.class.getSimpleName()));
	}

	/** 注册业务对象命名空间，使 BOFactory 可识别 BO 类型 */
	protected void registerBONamespaces() {
		for (Class<?> item : BOFactory.loadClasses("org.colorcoding.ibas")) {
			BOFactory.register(item);
		}
	}

	/** 构造测试用导出模板（含 {@value #TEMPLATE_ITEM_COUNT} 个重复项） */
	protected ExportTemplate buildExportTemplate() {
		ExportTemplate template = new ExportTemplate();
		template.setBOCode(ExportTemplate.BUSINESS_OBJECT_CODE);
		String stamp = DateTimes.now().toString("yyyyMMddHHmmss");
		for (int i = 0; i < TEMPLATE_ITEM_COUNT; i++) {
			IExportTemplateItem item = template.getRepetitions().create();
			item.setItemID(String.format("%s-%s", stamp, i));
		}
		return template;
	}

	/** BigDecimal 比较（null 视为零） */
	protected void assertEqualsBD(String msg, BigDecimal expected, BigDecimal actual) {
		BigDecimal e = expected == null ? Decimals.VALUE_ZERO : expected;
		BigDecimal a = actual == null ? Decimals.VALUE_ZERO : actual;
		assertEquals(msg + " expected=" + e + ", actual=" + a, 0, e.compareTo(a));
	}
}
