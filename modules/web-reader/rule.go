package main

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/andybalholm/cascadia"
	"github.com/antchfx/htmlquery"
	"github.com/dlclark/regexp2"
	"github.com/dop251/goja"
	"github.com/ohler55/ojg/jp"
	"golang.org/x/net/html"
)

var errUnsupported = errors.New("this book source uses a rule or browser capability unavailable on Web")

type ruleScope struct {
	ctx    context.Context
	engine *Engine
	source Source
	base   string
	key    string
	page   int
	values map[string]string
}

func (s *ruleScope) expand(rule string, input any) (string, error) {
	for offset := 0; ; {
		start := strings.Index(rule[offset:], "{{")
		if start < 0 {
			return rule, nil
		}
		start += offset
		end := strings.Index(rule[start+2:], "}}")
		if end < 0 {
			return "", errInvalid
		}
		end += start + 2
		value, err := s.javascript(rule[start+2:end], input)
		if err != nil {
			return "", err
		}
		replacement := ruleString(value)
		rule = rule[:start] + replacement + rule[end+2:]
		offset = start + len(replacement)
	}
}

func (s *ruleScope) javascript(script string, input any) (any, error) {
	ctx, cancel := context.WithTimeout(s.ctx, 3*time.Second)
	defer cancel()
	vm := goja.New()
	interrupt := context.AfterFunc(ctx, func() { vm.Interrupt(ctx.Err()) })
	defer interrupt()

	bridge := vm.NewObject()
	bridge.Set("ajax", func(address string) string {
		response, _, err := s.engine.fetch(ctx, s.source, s.base, address)
		if err != nil {
			panic(vm.NewGoError(err))
		}
		return response
	})
	bridge.Set("get", func(key string) string { return s.values[key] })
	bridge.Set("put", func(key, value string) string {
		if s.values == nil {
			s.values = make(map[string]string)
		}
		s.values[key] = value
		return value
	})
	bridge.Set("base64Encode", func(value string) string {
		return base64.StdEncoding.EncodeToString([]byte(value))
	})
	bridge.Set("base64Decode", func(value string) string {
		decoded, _ := base64.RawStdEncoding.DecodeString(strings.TrimRight(value, "="))
		return string(decoded)
	})
	bridge.Set("log", func(string) {})
	vm.Set("java", bridge)
	vm.Set("baseUrl", s.base)
	vm.Set("key", s.key)
	vm.Set("page", s.page)
	if node, ok := input.(*html.Node); ok {
		input = htmlquery.OutputHTML(node, true)
	}
	vm.Set("result", input)
	vm.Set("src", input)

	if s.source.JSLib != "" {
		library := strings.TrimSpace(s.source.JSLib)
		if _, err := vm.RunString(library); err != nil {
			return nil, fmt.Errorf("source JavaScript library: %w", errUnsupported)
		}
	}
	program, err := goja.Compile("rule", script, false)
	if err != nil {
		program, err = goja.Compile("rule", "(function(){\n"+script+"\n})()", false)
	}
	if err != nil {
		return nil, fmt.Errorf("invalid JavaScript rule: %w", errInvalid)
	}
	value, err := vm.RunProgram(program)
	if err != nil {
		if ctx.Err() != nil {
			return nil, ctx.Err()
		}
		return nil, fmt.Errorf("source JavaScript failed: %w", errUnsupported)
	}
	return value.Export(), nil
}

func (s *ruleScope) selectValues(input any, rule string) ([]any, error) {
	rule = strings.TrimSpace(rule)
	if rule == "" {
		return nil, nil
	}
	lower := strings.ToLower(rule)
	if strings.HasPrefix(lower, "@js:") || strings.HasPrefix(lower, "<js>") {
		code := rule[4:]
		if strings.HasPrefix(lower, "<js>") && strings.HasSuffix(lower, "</js>") {
			code = code[:len(code)-5]
		}
		value, err := s.javascript(code, input)
		if value == nil {
			return nil, err
		}
		if list, ok := value.([]any); ok {
			return list, err
		}
		return []any{value}, err
	}
	expanded, err := s.expand(rule, input)
	if err != nil {
		return nil, err
	}
	if expanded != rule && (strings.HasPrefix(rule, "{{") || !strings.Contains(expanded, "@") &&
		!strings.HasPrefix(expanded, "$") && !strings.HasPrefix(expanded, "//")) {
		return []any{expanded}, nil
	}
	parts := strings.SplitN(expanded, "##", 4)
	var values []any
	if parts[0] == "" {
		values = []any{input}
	} else {
		values, err = selectors(input, parts[0])
		if err != nil {
			return nil, err
		}
	}
	if len(parts) > 1 && parts[1] != "" {
		pattern, err := regexp2.Compile(parts[1], 0)
		if err != nil {
			return nil, fmt.Errorf("invalid replacement rule: %w", errInvalid)
		}
		pattern.MatchTimeout = 150 * time.Millisecond
		replacement := ""
		if len(parts) > 2 {
			replacement = parts[2]
		}
		for index, value := range values {
			text, err := pattern.Replace(ruleString(value), replacement, -1, -1)
			if err != nil {
				return nil, fmt.Errorf("replacement rule: %w", err)
			}
			values[index] = text
		}
	}
	return values, nil
}

func (s *ruleScope) string(input any, rule string) (string, error) {
	values, err := s.selectValues(input, rule)
	if err != nil || len(values) == 0 {
		return "", err
	}
	return strings.TrimSpace(ruleString(values[0])), nil
}

func selectors(input any, rule string) ([]any, error) {
	var values []any
	logical, separator := splitSelector(rule)
	for _, item := range logical {
		result, err := selectOne(input, strings.TrimSpace(item))
		if err != nil {
			return nil, err
		}
		if separator == "||" && len(result) > 0 && ruleString(result[0]) != "" {
			return result, nil
		}
		values = append(values, result...)
	}
	return values, nil
}

func splitSelector(rule string) ([]string, string) {
	for _, operator := range []string{"||", "&&"} {
		if strings.Contains(rule, operator) {
			return strings.Split(rule, operator), operator
		}
	}
	return []string{rule}, ""
}

func selectOne(input any, rule string) ([]any, error) {
	lower := strings.ToLower(rule)
	if strings.HasPrefix(lower, "@json:") || strings.HasPrefix(rule, "$") {
		if strings.HasPrefix(lower, "@json:") {
			rule = strings.TrimSpace(rule[6:])
		}
		if text, ok := input.(string); ok {
			if err := json.Unmarshal([]byte(text), &input); err != nil {
				return nil, err
			}
		}
		expression, err := jp.ParseString(rule)
		if err != nil {
			return nil, fmt.Errorf("invalid JSONPath: %w", errInvalid)
		}
		return expression.Get(input), nil
	}
	doc, ok := input.(*html.Node)
	if !ok {
		text, ok := input.(string)
		if !ok {
			return nil, errUnsupported
		}
		var err error
		doc, err = html.Parse(strings.NewReader(text))
		if err != nil {
			return nil, err
		}
	}
	if strings.HasPrefix(lower, "@xpath:") || strings.HasPrefix(rule, "/") {
		if strings.HasPrefix(lower, "@xpath:") {
			rule = strings.TrimSpace(rule[7:])
		}
		nodes, err := htmlquery.QueryAll(doc, rule)
		if err != nil {
			return nil, fmt.Errorf("invalid XPath: %w", errInvalid)
		}
		values := make([]any, 0, len(nodes))
		for _, node := range nodes {
			values = append(values, node)
		}
		return values, nil
	}
	return cssValues(doc, rule)
}

func cssValues(doc *html.Node, rule string) ([]any, error) {
	explicit := strings.HasPrefix(strings.ToLower(rule), "@css:")
	if explicit {
		rule = rule[5:]
	}
	parts := strings.Split(rule, "@")
	nodes := []*html.Node{doc}
	for index, part := range parts {
		part = strings.TrimSpace(part)
		if part == "" {
			continue
		}
		last := index == len(parts)-1
		if last && (isHTMLValue(part) || doc.Type == html.ElementNode && len(parts) == 1 && hasAttr(doc, part) ||
			len(parts) > 1 && (explicit || !isNativeSelector(part))) {
			values := make([]any, 0, len(nodes))
			for _, node := range nodes {
				if value := htmlValue(node, part); value != "" {
					values = append(values, value)
				}
			}
			return values, nil
		}
		var position *int
		if !explicit {
			part, position = nativeSelector(part)
		}
		query, err := cascadia.Compile(part)
		if err != nil {
			return nil, fmt.Errorf("invalid CSS selector: %w", errInvalid)
		}
		var result []*html.Node
		for _, node := range nodes {
			matches := cascadia.QueryAll(node, query)
			if position == nil {
				result = append(result, matches...)
			} else {
				at := *position
				if at < 0 {
					at += len(matches)
				}
				if at >= 0 && at < len(matches) {
					result = append(result, matches[at])
				}
			}
		}
		nodes = result
	}
	values := make([]any, 0, len(nodes))
	for _, node := range nodes {
		values = append(values, node)
	}
	return values, nil
}

func isNativeSelector(rule string) bool {
	return strings.HasPrefix(rule, "class.") || strings.HasPrefix(rule, "id.") ||
		strings.HasPrefix(rule, "tag.") || rule == "children"
}

func nativeSelector(rule string) (string, *int) {
	if rule == "children" {
		return "*", nil
	}
	if !isNativeSelector(rule) {
		return rule, nil
	}
	pieces := strings.Split(rule, ".")
	var position *int
	if len(pieces) >= 3 {
		var index int
		if _, err := fmt.Sscanf(pieces[len(pieces)-1], "%d", &index); err == nil {
			position = &index
			pieces = pieces[:len(pieces)-1]
		}
	}
	prefix := map[string]string{"class": ".", "id": "#", "tag": ""}[pieces[0]]
	return prefix + strings.Join(pieces[1:], "."), position
}

func isHTMLValue(part string) bool {
	switch part {
	case "text", "ownText", "textNodes", "html", "all":
		return true
	default:
		return false
	}
}

func hasAttr(node *html.Node, attr string) bool {
	for _, value := range node.Attr {
		if value.Key == attr {
			return true
		}
	}
	return false
}

func htmlValue(node *html.Node, part string) string {
	switch part {
	case "text":
		return htmlquery.InnerText(node)
	case "ownText", "textNodes":
		var texts []string
		for child := node.FirstChild; child != nil; child = child.NextSibling {
			if child.Type == html.TextNode {
				texts = append(texts, child.Data)
			}
		}
		return strings.Join(texts, " ")
	case "html":
		return htmlquery.OutputHTML(node, false)
	case "all":
		return htmlquery.OutputHTML(node, true)
	default:
		return htmlquery.SelectAttr(node, part)
	}
}

func ruleString(value any) string {
	switch result := value.(type) {
	case nil:
		return ""
	case string:
		return result
	case *html.Node:
		return htmlquery.InnerText(result)
	default:
		return fmt.Sprint(value)
	}
}
