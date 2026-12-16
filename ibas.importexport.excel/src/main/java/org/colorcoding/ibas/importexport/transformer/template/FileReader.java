package org.colorcoding.ibas.importexport.transformer.template;

import java.io.File;
import java.io.IOException;
import java.util.regex.Pattern;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;

/**
 * 文件读取者
 * 
 * @author Niuren.Zhu
 *
 */
public abstract class FileReader {
	// 清除正文中的零宽空格、单词连接符、BOM 和控制字符，保留制表符和换行。
	private static final Pattern INVISIBLE_CHARACTERS = Pattern.compile("[\u200B\u2060\uFEFF]|[\\p{Cc}&&[^\\t\\r\\n]]");

	private Template template;

	public final Template getTemplate() {
		return template;
	}

	public final void setTemplate(Template template) {
		this.template = template;
	}

	protected static String cleanCellValue(String value) {
		if (value == null || value.isEmpty()) {
			return value;
		}
		int start = 0;
		int end = value.length();
		while (start < end && isCellPadding(value.charAt(start))) {
			start++;
		}
		while (end > start && isCellPadding(value.charAt(end - 1))) {
			end--;
		}
		return INVISIBLE_CHARACTERS.matcher(value.substring(start, end)).replaceAll("");
	}

	private static boolean isCellPadding(char ch) {
		return Character.isSpaceChar(ch) || Character.isISOControl(ch) || Character.getType(ch) == Character.FORMAT;
	}

	public abstract void read(File file) throws ReadFileException, IOException, InvalidFormatException;
}
