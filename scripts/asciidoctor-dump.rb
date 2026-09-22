#!/usr/bin/env ruby
# frozen_string_literal: true

# Dumps Asciidoctor's parse tree as JSON.
#
# The Eclipse specification is unfinished, and where it is silent this project treats Asciidoctor
# -- the reference implementation the specification is being written from -- as the standard to
# match. This script is how that standard is read: it parses a document with Asciidoctor and
# prints what Asciidoctor made of it, so a rule in spec/ can cite an observation rather than a
# recollection.
#
# It is deliberately not an ASG emitter. It reports Asciidoctor's own model, in Asciidoctor's own
# vocabulary; mapping that onto a graph shape is the job of the specification pages in spec/.
#
#   scripts/asciidoctor-dump.rb FILE.adoc
#   echo '|===
#   | a | b
#   |===' | scripts/asciidoctor-dump.rb -

require 'asciidoctor'
require 'asciidoctor/table'
require 'json'

# Attributes Asciidoctor sets on every document; noise for our purposes.
INTRINSIC = %w[
  asciidoctor asciidoctor-version safe-mode-name safe-mode-unsafe safe-mode-safe safe-mode-server
  safe-mode-secure backend-html5 backend-html5-doctype-article basebackend-html
  basebackend-html-doctype-article doctype-article filetype-html htmlsyntax outfilesuffix
  embedded notitle max-include-depth max-attribute-value-size user-home
  localdate localyear localtime localdatetime docdate docyear doctime docdatetime
  backend doctype basebackend filetype attribute-undefined attribute-missing
  iconfont-remote caret cpp deg endsn ie ldquo lsquo mdash nbsp plus plusmn pp rarr rdquo rsquo
  sp startsb endsb vbar wj zwsp brvbar dagger daggerdbl cent copy curren dd deg divide frac12
  frac14 frac34 gt hellip laquo lt micro middot not para permil pound quot raquo reg sect sum
  there4 tilde times trade two-colons two-semicolons typographic-quotes amp apos ellipsis
  blank empty nbsp-or-space safe stylesdir stylesheet linkcss copycss iconsdir icons
  toc-placement toc-title table-caption figure-lable figure-caption example-caption
  appendix-caption appendix-refsig caution-caption chapter-refsig important-caption
  last-update-label manname-title note-caption part-refsig section-refsig tip-caption
  toc-title untitled-label version-label warning-caption prewrap webfonts authorcount
].freeze

def node(block)
  out = {
    'context' => block.context.to_s,
    'node_name' => block.node_name,
    'style' => block.style,
  }
  out['id'] = block.id if block.id
  out['title'] = block.title if block.title?
  out['level'] = block.level if block.respond_to?(:level) && block.level

  attrs = interesting_attributes(block)
  out['attributes'] = attrs unless attrs.empty?
  out['lineno'] = block.lineno if block.respond_to?(:lineno) && block.lineno

  case block.context
  when :table
    out.merge!(table(block))
  when :dlist
    out['items'] = block.items.map do |terms, description|
      {
        'terms' => Array(terms).map { |t| { 'text' => t.text, 'id' => t.id } },
        'description' => description.nil? ? nil : node(description),
      }
    end
  when :ulist, :olist, :colist
    out['items'] = block.items.map { |item| node(item) }
  when :list_item
    out['text'] = block.text? ? block.text : nil
    out['marker'] = block.marker
  when :listing, :literal, :verse, :pass, :stem
    out['source'] = block.source
  else
    out['text'] = block.text if block.respond_to?(:content_model) &&
                               block.content_model == :simple && block.respond_to?(:text)
  end

  if block.respond_to?(:blocks) && !block.blocks.empty? && block.context != :table
    out['blocks'] = block.blocks.map { |child| node(child) }
  end
  out.compact
end

def table(block)
  {
    'columns' => block.columns.map do |col|
      { 'width' => col.attributes['width'], 'colpcwidth' => col.attributes['colpcwidth'],
        'halign' => col.attributes['halign'], 'valign' => col.attributes['valign'],
        'style' => col.attributes['style'] }.compact
    end,
    'head' => rows(block.rows.head),
    'body' => rows(block.rows.body),
    'foot' => rows(block.rows.foot),
  }
end

def rows(rows)
  rows.map do |row|
    row.map do |cell|
      {
        'text' => safe_text(cell),
        'source' => cell.instance_variable_get(:@text),
        'colspan' => cell.colspan,
        'rowspan' => cell.rowspan,
        'halign' => cell.attributes['halign'],
        'valign' => cell.attributes['valign'],
        'style' => cell.style,
        # An AsciiDoc cell (a| ...) holds a nested document, which is its own block tree.
        'inner' => cell.style == :asciidoc ? cell.inner_document.blocks.map { |b| node(b) } : nil,
      }.compact
    end
  end
end

def safe_text(cell)
  cell.style == :asciidoc ? nil : cell.text
rescue StandardError => e
  "<text raised #{e.class}>"
end

def interesting_attributes(block)
  block.attributes.reject do |k, _|
    INTRINSIC.include?(k.to_s) || k.to_s.start_with?('attribute-') || k.is_a?(Integer)
  end
end

source = ARGV[0] == '-' ? $stdin.read : File.read(ARGV[0])
doc = Asciidoctor.load(source, safe: :safe, sourcemap: true, parse: true)

declared = doc.attributes.reject { |k, _| INTRINSIC.include?(k.to_s) }
puts JSON.pretty_generate({
  'asciidoctor' => Asciidoctor::VERSION,
  'doctitle' => doc.doctitle,
  'attributes' => declared,
  'blocks' => doc.blocks.map { |b| node(b) },
})
