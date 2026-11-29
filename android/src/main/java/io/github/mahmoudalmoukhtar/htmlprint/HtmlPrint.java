package io.github.mahmoudalmoukhtar.htmlprint;

import com.getcapacitor.Logger;

public class HtmlPrint {

    public String echo(String value) {
        Logger.info("Echo", value);
        return value;
    }
}
