package com.fuelcalculator.model;

import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlElementWrapper;
import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlProperty;
import com.fasterxml.jackson.dataformat.xml.annotation.JacksonXmlRootElement;

import java.util.ArrayList;
import java.util.List;

@JacksonXmlRootElement(localName = "menuItems")
public class MenuItems {

    @JacksonXmlElementWrapper(useWrapping = false)
    @JacksonXmlProperty(localName = "menuItem")
    private List<MenuItem> menuItem = new ArrayList<>();

    public List<MenuItem> getMenuItem() { return menuItem; }
    public void setMenuItem(List<MenuItem> menuItem) { this.menuItem = menuItem; }
}
