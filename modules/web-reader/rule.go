package main

import (
	"context"
	"crypto/md5"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/andybalholm/cascadia"
	"github.com/antchfx/htmlquery"
	"github.com/dlclark/regexp2"
	"github.com/dop251/goja"
	"github.com/ohler55/ojg/jp"
	"golang.org/x/net/html"
	"golang.org/x/text/encoding/simplifiedchinese"
)

var errUnsupported = errors.New("this book source uses a rule or browser capability unavailable on Web")

var (
	jsProgramCacheMu sync.RWMutex
	jsProgramCache   = map[string]*goja.Program{}
)

func compileJSProgram(script string) (*goja.Program, error) {
	jsProgramCacheMu.RLock()
	prog, ok := jsProgramCache[script]
	jsProgramCacheMu.RUnlock()
	if ok {
		return prog, nil
	}
	compiled, err := goja.Compile("rule", script, false)
	if err != nil {
		compiled, err = goja.Compile("rule", "(function(){\n"+script+"\n})()", false)
	}
	if err != nil {
		return nil, fmt.Errorf("invalid JavaScript rule: %w", errInvalid)
	}
	jsProgramCacheMu.Lock()
	if len(jsProgramCache) >= 512 {
		jsProgramCache = make(map[string]*goja.Program, 64)
	}
	jsProgramCache[script] = compiled
	jsProgramCacheMu.Unlock()
	return compiled, nil
}

type ruleScope struct {
	ctx        context.Context
	engine     *Engine
	source     Source
	base       string
	key        string
	page       int
	values     map[string]string
	sourceVar  string
	curContent any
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
		expr := strings.TrimSpace(rule[start+2 : end])
		var replacement string
		var err error
		if isTemplateSelectorExpr(expr) {
			selector := strings.TrimPrefix(expr, "@@")
			replacement, err = s.string(input, selector)
		} else {
			var value any
			value, err = s.javascript(expr, input)
			if err == nil {
				replacement = ruleString(value)
			}
		}
		if err != nil {
			return "", err
		}
		rule = rule[:start] + replacement + rule[end+2:]
		offset = start + len(replacement)
	}
}

func isTemplateSelectorExpr(expr string) bool {
	lower := strings.ToLower(expr)
	return strings.HasPrefix(expr, "@@") ||
		strings.HasPrefix(lower, "@css:") ||
		strings.HasPrefix(lower, "@xpath:") ||
		strings.HasPrefix(lower, "@json:") ||
		strings.HasPrefix(expr, "$.") ||
		strings.HasPrefix(expr, "$[") ||
		strings.HasPrefix(expr, "//")
}

func encodeURICharset(raw, cs string) string {
	norm := strings.ToLower(strings.TrimSpace(cs))
	if norm == "" || norm == "utf-8" || norm == "utf8" {
		return url.QueryEscape(raw)
	}
	var encoded []byte
	var err error
	switch norm {
	case "gbk", "gb2312", "gb18030":
		encoded, err = simplifiedchinese.GB18030.NewEncoder().Bytes([]byte(raw))
	default:
		return url.QueryEscape(raw)
	}
	if err != nil {
		return url.QueryEscape(raw)
	}
	return url.QueryEscape(string(encoded))
}

func (s *ruleScope) javascript(script string, input any) (any, error) {
	ctx, cancel := context.WithTimeout(s.ctx, 3*time.Second)
	defer cancel()
	vm := goja.New()
	interrupt := context.AfterFunc(ctx, func() { vm.Interrupt(ctx.Err()) })
	defer interrupt()

	contentInput := input
	if contentInput == nil {
		contentInput = s.curContent
	}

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
	bridge.Set("setContent", func(call goja.FunctionCall) goja.Value {
		if len(call.Arguments) > 0 {
			contentInput = call.Arguments[0].Export()
			s.curContent = contentInput
		}
		if len(call.Arguments) > 1 {
			if nextBase := strings.TrimSpace(call.Arguments[1].String()); nextBase != "" {
				s.base = nextBase
			}
		}
		return goja.Undefined()
	})
	bridge.Set("getString", func(call goja.FunctionCall) goja.Value {
		if len(call.Arguments) == 0 {
			return vm.ToValue("")
		}
		rule := call.Arguments[0].String()
		isURL := len(call.Arguments) > 1 && call.Arguments[1].ToBoolean()
		val, err := s.string(contentInput, rule)
		if err != nil {
			return vm.ToValue("")
		}
		if isURL && val != "" {
			val = absoluteURL(s.base, val)
		}
		return vm.ToValue(val)
	})
	bridge.Set("getStringList", func(call goja.FunctionCall) goja.Value {
		if len(call.Arguments) == 0 {
			return vm.ToValue([]string{})
		}
		rule := call.Arguments[0].String()
		isURL := len(call.Arguments) > 1 && call.Arguments[1].ToBoolean()
		vals, err := s.selectValues(contentInput, rule)
		if err != nil {
			return vm.ToValue([]string{})
		}
		out := make([]string, 0, len(vals))
		for _, v := range vals {
			text := strings.TrimSpace(ruleString(v))
			if isURL && text != "" {
				text = absoluteURL(s.base, text)
			}
			out = append(out, text)
		}
		return vm.ToValue(out)
	})
	bridge.Set("getElements", func(rule string) []string {
		vals, err := s.selectValues(contentInput, rule)
		if err != nil {
			return []string{}
		}
		out := make([]string, 0, len(vals))
		for _, v := range vals {
			if node, ok := v.(*html.Node); ok {
				out = append(out, htmlquery.OutputHTML(node, true))
			} else {
				out = append(out, ruleString(v))
			}
		}
		return out
	})
	bridge.Set("base64Encode", func(value string) string {
		return base64.StdEncoding.EncodeToString([]byte(value))
	})
	bridge.Set("base64Decode", func(value string) string {
		cleaned := strings.TrimRight(strings.TrimSpace(value), "=")
		decoded, err := base64.RawStdEncoding.DecodeString(cleaned)
		if err != nil {
			decoded, _ = base64.RawURLEncoding.DecodeString(cleaned)
		}
		return string(decoded)
	})
	bridge.Set("hexEncodeToString", func(value string) string {
		return hex.EncodeToString([]byte(value))
	})
	bridge.Set("hexDecodeToString", func(value string) string {
		decoded, _ := hex.DecodeString(strings.TrimSpace(value))
		return string(decoded)
	})
	bridge.Set("md5Encode", func(value string) string {
		sum := md5.Sum([]byte(value))
		return hex.EncodeToString(sum[:])
	})
	bridge.Set("md5Encode16", func(value string) string {
		sum := md5.Sum([]byte(value))
		return hex.EncodeToString(sum[:])[8:24]
	})
	bridge.Set("encodeURI", func(call goja.FunctionCall) goja.Value {
		if len(call.Arguments) == 0 {
			return vm.ToValue("")
		}
		raw := call.Arguments[0].String()
		cs := "utf-8"
		if len(call.Arguments) > 1 {
			cs = call.Arguments[1].String()
		}
		return vm.ToValue(encodeURICharset(raw, cs))
	})
	bridge.Set("getCookie", func(call goja.FunctionCall) goja.Value {
		if len(call.Arguments) == 0 || s.engine == nil {
			return vm.ToValue("")
		}
		tag := strings.TrimSpace(call.Arguments[0].String())
		key := ""
		if len(call.Arguments) > 1 {
			key = strings.TrimSpace(call.Arguments[1].String())
		}
		target := tag
		if !strings.HasPrefix(target, "http://") && !strings.HasPrefix(target, "https://") {
			target = s.source.URL
		}
		parsed, err := url.Parse(target)
		if err != nil {
			return vm.ToValue("")
		}
		jar := s.engine.client(s.source).Jar
		if jar == nil {
			return vm.ToValue("")
		}
		cookies := jar.Cookies(parsed)
		if key != "" {
			for _, c := range cookies {
				if c.Name == key {
					return vm.ToValue(c.Value)
				}
			}
			return vm.ToValue("")
		}
		parts := make([]string, 0, len(cookies))
		for _, c := range cookies {
			parts = append(parts, c.Name+"="+c.Value)
		}
		return vm.ToValue(strings.Join(parts, "; "))
	})
	bridge.Set("timeFormat", func(ms int64) string {
		return time.UnixMilli(ms).Format("2006/01/02 15:04")
	})
	bridge.Set("timeFormatUTC", func(ms int64, format string, sh int) string {
		loc := time.FixedZone("UTC", sh*3600)
		t := time.UnixMilli(ms).In(loc)
		if format == "" {
			return t.Format("2006-01-02 15:04:05")
		}
		goFmt := strings.NewReplacer(
			"yyyy", "2006", "MM", "01", "dd", "02",
			"HH", "15", "mm", "04", "ss", "05",
		).Replace(format)
		return t.Format(goFmt)
	})
	bridge.Set("t2s", func(value string) string { return value })
	bridge.Set("s2t", func(value string) string { return value })
	bridge.Set("toast", func(string) {})
	bridge.Set("longToast", func(string) {})
	bridge.Set("log", func(string) {})
	vm.Set("java", bridge)

	srcObj := vm.NewObject()
	srcObj.Set("getKey", func() string { return s.source.URL })
	srcObj.Set("bookSourceUrl", s.source.URL)
	srcObj.Set("bookSourceName", s.source.Name)
	srcObj.Set("getVariable", func() string { return s.sourceVar })
	srcObj.Set("setVariable", func(v string) { s.sourceVar = v })
	vm.Set("source", srcObj)

	vm.Set("baseUrl", s.base)
	vm.Set("key", s.key)
	vm.Set("page", s.page)
	jsInput := input
	if node, ok := input.(*html.Node); ok {
		jsInput = htmlquery.OutputHTML(node, true)
	}
	vm.Set("result", jsInput)
	vm.Set("src", jsInput)

	if s.source.JSLib != "" {
		library := strings.TrimSpace(s.source.JSLib)
		libProg, err := compileJSProgram(library)
		if err != nil {
			return nil, fmt.Errorf("source JavaScript library: %w", errUnsupported)
		}
		if _, err := vm.RunProgram(libProg); err != nil {
			return nil, fmt.Errorf("source JavaScript library: %w", errUnsupported)
		}
	}
	program, err := compileJSProgram(script)
	if err != nil {
		return nil, err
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

// splitChainedJS splits a rule into a leading selector part and an optional trailing @js:/<js> script.
func splitChainedJS(rule string) (prefix string, jsCode string, hasJS bool) {
	lower := strings.ToLower(rule)
	if strings.HasPrefix(lower, "@js:") {
		return "", rule[4:], true
	}
	if strings.HasPrefix(lower, "<js>") {
		if end := strings.Index(lower, "</js>"); end >= 4 {
			return "", rule[4:end], true
		}
		return "", rule[4:], true
	}
	// Look for chained \n@js: or @js: or <js>...</js> after a selector.
	if idx := strings.Index(lower, "\n@js:"); idx >= 0 {
		return strings.TrimSpace(rule[:idx]), rule[idx+5:], true
	}
	if idx := strings.Index(lower, "@js:"); idx > 0 {
		return strings.TrimSpace(rule[:idx]), rule[idx+4:], true
	}
	if idx := strings.Index(lower, "<js>"); idx > 0 {
		code := rule[idx+4:]
		if end := strings.Index(strings.ToLower(code), "</js>"); end >= 0 {
			code = code[:end]
		}
		return strings.TrimSpace(rule[:idx]), code, true
	}
	return rule, "", false
}

func (s *ruleScope) selectValues(input any, rule string) ([]any, error) {
	rule = strings.TrimSpace(rule)
	if rule == "" {
		return nil, nil
	}
	prefix, jsCode, hasJS := splitChainedJS(rule)
	if hasJS && prefix == "" {
		value, err := s.javascript(jsCode, input)
		if value == nil {
			return nil, err
		}
		if list, ok := value.([]any); ok {
			return list, err
		}
		return []any{value}, err
	}
	if hasJS && prefix != "" {
		baseValues, err := s.selectValues(input, prefix)
		if err != nil {
			return nil, err
		}
		var jsIn any
		switch len(baseValues) {
		case 0:
			jsIn = ""
		case 1:
			jsIn = baseValues[0]
		default:
			jsIn = baseValues
		}
		value, err := s.javascript(jsCode, jsIn)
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
	if expanded != rule && !strings.Contains(expanded, "##") && (strings.HasPrefix(rule, "{{") || !strings.Contains(expanded, "@") &&
		!strings.HasPrefix(expanded, "$") && !strings.HasPrefix(expanded, "//")) {
		return []any{expanded}, nil
	}
	firstOnly := strings.HasSuffix(expanded, "###")
	work := expanded
	if firstOnly {
		work = strings.TrimSuffix(work, "###")
	}
	parts := strings.SplitN(work, "##", 4)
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
		replaceCount := -1
		if firstOnly {
			replaceCount = 1
		}
		for index, value := range values {
			text, err := pattern.Replace(ruleString(value), replacement, -1, replaceCount)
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
		// Handle Legado's "children" selector as direct element children only.
		if !explicit && (part == "children" || strings.HasPrefix(part, "children.")) {
			var position *int
			if idxStr, ok := strings.CutPrefix(part, "children."); ok {
				if n, err := strconv.Atoi(idxStr); err == nil {
					position = &n
				}
			}
			var result []*html.Node
			for _, node := range nodes {
				var kids []*html.Node
				for c := node.FirstChild; c != nil; c = c.NextSibling {
					if c.Type == html.ElementNode {
						kids = append(kids, c)
					}
				}
				if position == nil {
					result = append(result, kids...)
				} else {
					at := *position
					if at < 0 {
						at += len(kids)
					}
					if at >= 0 && at < len(kids) {
						result = append(result, kids[at])
					}
				}
			}
			nodes = result
			continue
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
		strings.HasPrefix(rule, "tag.") || rule == "children" || strings.HasPrefix(rule, "children.")
}

func nativeSelector(rule string) (string, *int) {
	if !isNativeSelector(rule) {
		return rule, nil
	}
	pieces := strings.Split(rule, ".")
	var position *int
	if len(pieces) >= 3 {
		if index, err := strconv.Atoi(pieces[len(pieces)-1]); err == nil {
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
