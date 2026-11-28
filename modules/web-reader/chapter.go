package main

import (
	"html"
	"strings"

	xhtml "golang.org/x/net/html"
)

type WebParagraph struct {
	HTML  string `json:"html"`
	Start int    `json:"start"`
	End   int    `json:"endExclusive"`
}

type WebChapter struct {
	Title          string         `json:"title"`
	CharacterCount int            `json:"characterCount"`
	Paragraphs     []WebParagraph `json:"paragraphs"`
}

func utf16Length(text string) int {
	length := 0
	for _, r := range text {
		length++
		if r > 0xFFFF {
			length++
		}
	}
	return length
}

func plainHTML(input string) string {
	if !strings.Contains(input, "<") {
		return html.UnescapeString(input)
	}
	root, err := xhtml.Parse(strings.NewReader(input))
	if err != nil {
		return input
	}
	var text strings.Builder
	var walk func(*xhtml.Node)
	walk = func(node *xhtml.Node) {
		if node.Type == xhtml.TextNode {
			text.WriteString(node.Data)
			return
		}
		block := false
		if node.Type == xhtml.ElementNode {
			switch node.Data {
			case "script", "style", "template", "noscript", "head":
				return
			case "br":
				text.WriteByte('\n')
				return
			case "img":
				text.WriteRune('\uFFFC')
				return
			case "p", "div", "section", "article", "li", "blockquote", "h1", "h2", "h3", "pre":
				block = true
			}
		}
		if block {
			text.WriteByte('\n')
		}
		for child := node.FirstChild; child != nil; child = child.NextSibling {
			walk(child)
		}
		if block {
			text.WriteByte('\n')
		}
	}
	walk(root)
	return text.String()
}

func semanticChapter(title, body string) WebChapter {
	result := WebChapter{Title: title, Paragraphs: []WebParagraph{}}
	body = strings.ReplaceAll(plainHTML(body), "\r\n", "\n")
	for _, line := range strings.Split(body, "\n") {
		line = strings.TrimSpace(line)
		if line == "" || line == "[newpage]" || len(result.Paragraphs) == 0 && line == title {
			continue
		}
		line = "　　" + line
		start := result.CharacterCount
		// Android counts the separator after every paragraph, including the last.
		result.CharacterCount += utf16Length(line) + 1
		result.Paragraphs = append(result.Paragraphs, WebParagraph{html.EscapeString(line), start, result.CharacterCount})
	}
	return result
}
