// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum.shared

const val LOG_TAG: String = "LiturgiaHorarum"

const val prayerTextExtractionScript: String = """
(function() {
  var body = document.body;
  if (!body) return '[]';
  body.querySelectorAll('[data-reader-inline-group]').forEach(function(group) {
    while (group.firstChild) group.parentNode.insertBefore(group.firstChild, group);
    group.remove();
  });
  var oldHighlights = body.querySelectorAll('[data-reader-highlight]');
  oldHighlights.forEach(function(element) { element.removeAttribute('data-reader-highlight'); });
  body.querySelectorAll('[data-reader-line]').forEach(function(element) {
    element.removeAttribute('data-reader-line');
  });
  var blockTags = { DIV: true, P: true, TABLE: true, TD: true, LI: true, BLOCKQUOTE: true };
  var ignoredTags = 'H1,H2,H3,H4,H5,H6,SCRIPT,STYLE,NOSCRIPT,SELECT,OPTION,BUTTON,INPUT,TEXTAREA,SVG,IFRAME,CANVAS';
  function isPsalmCitation(element) {
    return element.matches('div.aka') && !!element.querySelector('i');
  }
  function isExcluded(element) {
    var style = window.getComputedStyle(element);
    return element.matches(ignoredTags + ', .red, font[color="red"], [color="red"], [aria-hidden="true"]') ||
      style.display === 'none' || style.visibility === 'hidden' ||
      style.color.replace(/\s/g, '') === 'rgb(255,0,0)' || isPsalmCitation(element);
  }
  function cleanedText(element) {
    var clone = element.cloneNode(true);
    var liveNodes = [element].concat(Array.from(element.querySelectorAll('*')));
    var clonedNodes = [clone].concat(Array.from(clone.querySelectorAll('*')));
    for (var i = liveNodes.length - 1; i >= 0; i--) {
      if (isExcluded(liveNodes[i])) clonedNodes[i].remove();
    }
    return (clone.innerText || clone.textContent || '')
      .replace(/\s*\*+\s*/g, ', ')
      .replace(/\.\s+(?=Amen\b)/gi, ', ')
      .replace(/\s+/g, ' ')
      .trim();
  }
  function isOpeningPsalmAntiphon(element) {
    if (!element.matches('div.aka')) return false;
    var label = element.querySelector('.red');
    return !!label && /^\s*\d+\s*ant\./i.test(label.textContent);
  }
  function isPsalmTitle(element) {
    return element.matches('div.centered') && !!element.querySelector('p span.red');
  }
  function removeAntiphonPrefix(text, prefix) {
    var words = function(value) {
      return (value.match(/[A-Za-z0-9ĄĆĘŁŃÓŚŹŻąćęłńóśźż]+/g) || [])
        .map(function(word) { return word.toLowerCase(); });
    };
    var expected = words(prefix);
    var actual = words(text);
    if (!expected.length || actual.length < expected.length) return text;
    for (var i = 0; i < expected.length; i++) {
      if (expected[i] !== actual[i]) return text;
    }
    var wordMatches = text.match(/[A-Za-z0-9ĄĆĘŁŃÓŚŹŻąćęłńóśźż]+/g);
    var lastWord = wordMatches && wordMatches[expected.length - 1];
    var endIndex = text.indexOf(lastWord) + lastWord.length;
    return text.substring(endIndex).replace(/^[\s,.;:!?*†]+/, '');
  }
  function childBlocks(element) {
    var blocks = [];
    function findBlocks(parent) {
      Array.from(parent.children).forEach(function(child) {
        if (isExcluded(child)) return;
        if (blockTags[child.tagName]) blocks.push(child);
        else findBlocks(child);
      });
    }
    findBlocks(element);
    return blocks;
  }
  var highlightStyle = document.getElementById('lh-reader-highlight-style');
  if (!highlightStyle) {
    highlightStyle = document.createElement('style');
    highlightStyle.id = 'lh-reader-highlight-style';
    highlightStyle.textContent = '[data-reader-highlight="true"] { background-color: rgba(255, 220, 80, 0.42) !important; border-radius: 3px; }';
    document.head.appendChild(highlightStyle);
  }
  window.clearPrayerLineHighlight = function() {
    var highlighted = body.querySelector('[data-reader-highlight="true"]');
    if (highlighted) highlighted.removeAttribute('data-reader-highlight');
  };
  window.highlightPrayerLine = function(index) {
    window.clearPrayerLineHighlight();
    var line = body.querySelector('[data-reader-line="' + index + '"]');
    if (!line) return;
    line.setAttribute('data-reader-highlight', 'true');
    var bounds = line.getBoundingClientRect();
    if (bounds.top < 0 || bounds.bottom > window.innerHeight) {
      line.scrollIntoView({ behavior: 'smooth', block: 'center' });
    }
  };
  var lines = [];
  var pendingAntiphon = null;
  var activeAntiphonPrefix = null;
  function collect(element) {
    if (isExcluded(element)) return;
    var descendants = childBlocks(element);
    if (descendants.length) {
      descendants.forEach(collect);
      return;
    }
    var text = cleanedText(element);
    if (activeAntiphonPrefix && element.matches('div.nwc, div.wci')) {
      text = removeAntiphonPrefix(text, activeAntiphonPrefix.text);
      activeAntiphonPrefix = null;
    }
    if (!text) return;
    var lineIndex = lines.length;
    element.setAttribute('data-reader-line', String(lineIndex));
    lines.push({ text: text, line: lineIndex });
  }
  var inlineNodes = [];
  function flushInlineNodes() {
    if (!inlineNodes.length) return;
    var group = document.createElement('span');
    group.setAttribute('data-reader-inline-group', 'true');
    inlineNodes[0].parentNode.insertBefore(group, inlineNodes[0]);
    inlineNodes.forEach(function(node) { group.appendChild(node); });
    inlineNodes = [];
    collect(group);
  }
  var seenElements = 0;
  Array.from(body.childNodes).forEach(function(node) {
    if (node.nodeType === 1) {
      if (seenElements < 2) {
        seenElements++;
        return;
      }
      seenElements++;
      if (isOpeningPsalmAntiphon(node)) {
        var endingMarker = /†\s*$/.test(node.textContent);
        pendingAntiphon = { text: cleanedText(node), hasEndingMarker: endingMarker };
        activeAntiphonPrefix = null;
      } else if (isPsalmTitle(node)) {
        activeAntiphonPrefix = pendingAntiphon && pendingAntiphon.hasEndingMarker
          ? { text: pendingAntiphon.text }
          : null;
        pendingAntiphon = null;
      }
      if (isExcluded(node)) {
        flushInlineNodes();
      } else if (blockTags[node.tagName]) {
        flushInlineNodes();
        collect(node);
      } else {
        inlineNodes.push(node);
      }
    } else if (node.nodeType === 3 && seenElements >= 2 && node.textContent.trim()) {
      inlineNodes.push(node);
    }
  });
  flushInlineNodes();
  return JSON.stringify(lines);
})()
"""

const val xhtmlHeader: String = """<?xml version="1.0" encoding="utf-8"?><!DOCTYPE html>
<html>
<head>
  <meta http-equiv="Content-Type" content="text/html; charset=utf-8"/>
  <title></title>
  <style type="text/css">
/*<![CDATA[*/
  h3.centered {text-align: center}
  div.aka {text-indent: 3ex}
  div.wci {margin-left: 2ex}
  div.nwc {margin-left: 0px}
  div.right {text-align: right}
  div.red {color: red}
  div.right_red {color: red; text-align: right}
  div.centered {text-align: center}
  div.centered_red {color: red; text-align: center}
  span.red {color: red}
  /*]]>*/
  </style>
"""

const val headerDay = """
  <style>body{color:black}</style>
</head>
    <body style="background-color:white;">
"""

const val headerNight = """
  <style>body{color:white}</style>
</head>
    <body style="background-color:black;">
"""

const val xhtmlFooter: String = "\n</body></html>"
