package android.util

import java.io.Reader
import java.lang.reflect.Proxy
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamReader
import org.xmlpull.v1.XmlPullParser

/** Host-only adapter for the exact JAR's XmlPullParser calls in AttachmentImporter.
 * No DTD/external resources, no lenient unknown methods. Android parser not exercised. */
object Xml {
    @JvmStatic fun newPullParser(): XmlPullParser {
        lateinit var reader:XMLStreamReader
        var depth=0
        var event=XmlPullParser.START_DOCUMENT
        val factory=XMLInputFactory.newFactory().apply {
            setProperty(XMLInputFactory.IS_NAMESPACE_AWARE,true)
            setProperty(XMLInputFactory.IS_COALESCING,true)
            setProperty(XMLInputFactory.SUPPORT_DTD,false)
            setProperty("javax.xml.stream.isSupportingExternalEntities",false)
        }
        fun advance():Int {
            if(event==XmlPullParser.END_TAG) depth--
            while(reader.hasNext()) {
                event=when(reader.next()) {
                    XMLStreamConstants.START_ELEMENT -> {depth++;XmlPullParser.START_TAG}
                    XMLStreamConstants.END_ELEMENT -> XmlPullParser.END_TAG
                    XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE, XMLStreamConstants.CDATA -> XmlPullParser.TEXT
                    XMLStreamConstants.END_DOCUMENT -> XmlPullParser.END_DOCUMENT
                    XMLStreamConstants.DTD -> error("DTD not allowed")
                    else -> continue
                }
                return event
            }
            return XmlPullParser.END_DOCUMENT
        }
        return Proxy.newProxyInstance(XmlPullParser::class.java.classLoader,arrayOf(XmlPullParser::class.java)){_,m,args->
            when(m.name) {
                "setFeature" -> {
                    check((args[0]==XmlPullParser.FEATURE_PROCESS_NAMESPACES && args[1]==true) ||
                          (args[0]==XmlPullParser.FEATURE_PROCESS_DOCDECL && args[1]==false))
                    null
                }
                "setInput" -> { reader=factory.createXMLStreamReader(args[0] as Reader);depth=0;event=XmlPullParser.START_DOCUMENT;null }
                "getEventType" -> event
                "getDepth" -> depth
                "getName" -> if(reader.hasName())reader.localName else null
                "getNamespace" -> if(reader.hasName())reader.namespaceURI.orEmpty() else ""
                "getText" -> if(reader.hasText())reader.text else ""
                "getAttributeValue" -> reader.getAttributeValue(args[0] as String?,args[1] as String)
                "next" -> advance()
                "nextText" -> {
                    check(event==XmlPullParser.START_TAG)
                    val value=reader.elementText
                    event=XmlPullParser.END_TAG
                    value
                }
                else -> error("Unsupported host XML method: "+m.name)
            }
        } as XmlPullParser
    }
}
