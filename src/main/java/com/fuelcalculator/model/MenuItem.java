package com.fuelcalculator.model;

import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlProperty;

public class MenuItem {

    @JacksonXmlProperty(localName = "text")
    private String text;

    @JacksonXmlProperty(localName = "value")
    private String value;

    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
    public String getValue() { return value; }
    public void setValue(String value) { this.value = value; }
}
