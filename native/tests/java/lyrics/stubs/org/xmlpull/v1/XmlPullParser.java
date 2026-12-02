package org.xmlpull.v1;

/** Compile-time stand-in with just what the reference parser uses. */
public interface XmlPullParser {
    int END_DOCUMENT = 1, START_TAG = 2, END_TAG = 3, TEXT = 4;

    void setInput(java.io.Reader in) throws Exception;
    int getEventType() throws Exception;
    int next() throws Exception;
    String getName();
    String getText();
    String getAttributeValue(String namespace, String name);
    int getAttributeCount();
    String getAttributeName(int index);
    String getAttributeValue(int index);
}
