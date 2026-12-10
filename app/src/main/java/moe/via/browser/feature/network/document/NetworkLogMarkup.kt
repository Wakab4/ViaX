package moe.via.browser.feature.network.document

import android.text.Html
import moe.via.browser.feature.network.NetworkLogLabels
import moe.via.browser.feature.network.PageRequest

/** u9.d.c and u9.c.h preserve the original raw URL row and innerHTML-based filtering. */
internal object NetworkLogMarkup {
    fun row(entry: PageRequest, time: String, labels: NetworkLogLabels): String = buildString {
        append("<div class=\"box")
        if (entry.blocked) append(" block")
        append("\"><a href=\"").append(entry.url).append("\" title=\"").append(entry.url)
        append("\"></a><p class=\"title\">").append(time).append("<font class=\"tag\">")
        append(Html.escapeHtml(if (entry.blocked) labels.blocked else labels.loaded)).append("</font>")
        if (entry.extension.isNotEmpty()) append("<font class=\"res tag\">").append(entry.extension).append("</font>")
        append("</p><p class=\"url\">").append(entry.url).append("</p></div>")
    }

    fun filter(labels: NetworkLogLabels) = """<div id="filter-box"><select id="filter" onchange="filterChange()"><option value="">${Html.escapeHtml(labels.all)}</option><option value="js">JS</option><option value="css">CSS</option><option value="ico|png|jpg|gif|jpeg|webp|svg|avif">${Html.escapeHtml(labels.image)}</option><option value="block">${Html.escapeHtml(labels.blocked)}</option><option value="~js|css|ico|png|jpg|gif|jpeg|webp|svg|avif|block">${Html.escapeHtml(labels.other)}</option></select></div>"""

    const val boldDomainScript = """function getDomain(a){var b=a.split("/"),c="";return a.indexOf("://")>-0&&b.length>2&&""!=b[2]&&(c=b[2]),c}function boldDomain(){var b,c,d,a=document.getElementsByClassName("url");for(d=a.length-1;d>=0;d--)b=a[d].innerHTML,c=getDomain(b),""!=c&&(a[d].innerHTML=b.replace(c,"<b>"+c+"</b>"))}boldDomain();"""

    const val filterScript = """function filterChange(){var filter=document.getElementById("filter");var filterValue=filter.value;var inverted=filterValue.charAt(0)=="~";if(inverted)filterValue=filterValue.substring(1);var rules=filterValue.split("|");var entries=document.getElementsByClassName("box");for(var i=0;i<entries.length;i++){var entry=entries[i];var extension=entry.querySelector(".res");var match=!filterValue||(extension&&rules.indexOf(extension.textContent)>=0)||(entry.classList.contains("block")&&rules.indexOf("block")>=0);entry.style.display=inverted!=Boolean(match)?"block":"none"}filter.blur()}"""
}
