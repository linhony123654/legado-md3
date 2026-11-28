package main

import (
	"fmt"
	"html"
	"net/url"
	"strconv"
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

const imagePlaceholderPrefix = "\uE000IMG:"
const imagePlaceholderSuffix = "\uE001"

func imageAttr(node *xhtml.Node) string {
	for _, key := range []string{"data-original", "data-src", "src"} {
		for _, attr := range node.Attr {
			if strings.EqualFold(attr.Key, key) {
				val := strings.TrimSpace(attr.Val)
				if val != "" && !strings.HasPrefix(strings.ToLower(val), "data:image/gif;base64,r0lgodlh") {
					return val
				}
			}
		}
	}
	return ""
}

func plainHTML(input string) string {
	text, _ := parseHTMLWithImages(input, "")
	return text
}

func parseHTMLWithImages(input, baseURL string) (string, []string) {
	if !strings.Contains(input, "<") {
		return html.UnescapeString(input), nil
	}
	root, err := xhtml.Parse(strings.NewReader(input))
	if err != nil {
		return input, nil
	}
	var text strings.Builder
	var images []string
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
				src := imageAttr(node)
				resolved := ""
				if src != "" {
					resolved = absoluteURL(baseURL, src)
				}
				if resolved != "" && len(images) < 64 {
					idx := len(images)
					images = append(images, resolved)
					text.WriteString(imagePlaceholderPrefix)
					text.WriteString(strconv.Itoa(idx))
					text.WriteString(imagePlaceholderSuffix)
				} else {
					text.WriteRune('\uFFFC')
				}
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
	return text.String(), images
}

func renderParagraphWithImages(line string, images []string) (plainForOffset string, renderedHTML string) {
	if !strings.Contains(line, imagePlaceholderPrefix) {
		return line, html.EscapeString(line)
	}
	var plain strings.Builder
	var out strings.Builder
	rest := line
	for {
		start := strings.Index(rest, imagePlaceholderPrefix)
		if start < 0 {
			plain.WriteString(rest)
			out.WriteString(html.EscapeString(rest))
			break
		}
		before := rest[:start]
		plain.WriteString(before)
		out.WriteString(html.EscapeString(before))
		afterPrefix := rest[start+len(imagePlaceholderPrefix):]
		end := strings.Index(afterPrefix, imagePlaceholderSuffix)
		if end < 0 {
			plain.WriteString(rest[start:])
			out.WriteString(html.EscapeString(rest[start:]))
			break
		}
		idx, err := strconv.Atoi(afterPrefix[:end])
		plain.WriteRune('\uFFFC')
		if err == nil && idx >= 0 && idx < len(images) {
			proxyURL := apiPrefix + "/image?path=" + url.QueryEscape(images[idx])
			fmt.Fprintf(&out, `<img class="chapter-img" loading="lazy" src="%s" alt="">`, html.EscapeString(proxyURL))
		}
		rest = afterPrefix[end+len(imagePlaceholderSuffix):]
	}
	return plain.String(), out.String()
}

func semanticChapter(title, body string) WebChapter {
	return semanticChapterWithBase(title, body, "")
}

func semanticChapterWithBase(title, body, baseURL string) WebChapter {
	result := WebChapter{Title: title, Paragraphs: []WebParagraph{}}
	parsed, images := parseHTMLWithImages(body, baseURL)
	parsed = strings.ReplaceAll(parsed, "\r\n", "\n")
	for _, line := range strings.Split(parsed, "\n") {
		line = strings.TrimSpace(line)
		if line == "" || line == "[newpage]" || len(result.Paragraphs) == 0 && line == title {
			continue
		}
		hasOnlyImage := strings.HasPrefix(line, imagePlaceholderPrefix) && strings.HasSuffix(line, imagePlaceholderSuffix) &&
			strings.Count(line, imagePlaceholderPrefix) == 1
		if !hasOnlyImage {
			line = "　　" + line
		}
		plainLine, renderedHTML := renderParagraphWithImages(line, images)
		start := result.CharacterCount
		// Android counts the separator after every paragraph, including the last.
		result.CharacterCount += utf16Length(plainLine) + 1
		result.Paragraphs = append(result.Paragraphs, WebParagraph{renderedHTML, start, result.CharacterCount})
	}
	return result
}
