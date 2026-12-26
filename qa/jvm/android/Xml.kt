package android.util

import org.kxml2.io.KXmlParser
import org.xmlpull.v1.XmlPullParser

object Xml {
    @JvmStatic fun newPullParser(): XmlPullParser {
        val parser = KXmlParser()
        return object : XmlPullParser by parser {
            override fun setFeature(name: String, state: Boolean) {
                // AOSP supports this false setting; standalone KXml2 omits the
                // feature and already reports it false. No relaxation in app.
                if (name == XmlPullParser.FEATURE_PROCESS_DOCDECL && !state && !parser.getFeature(name)) return
                parser.setFeature(name, state)
            }
        }
    }
}
