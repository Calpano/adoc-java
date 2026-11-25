# frozen_string_literal: true

# Records the documents Asciidoctor's own test suite parses, with the options it parses them with.
#
# Their tests carry their inputs inside Ruby code, so there is no corpus to copy. Loading this
# before a test file makes one: every outermost document created while a test runs is written to
# $RECORD_TO as a line of JSON, named after the test.
#
# What only Ruby can express is left out: extensions, custom converters and templates, and the
# DocBook and man page backends, which are not ours to match.

require 'json'

module CorpusRecorder
  KEPT = %i[attributes doctype safe standalone header_footer base_dir backend].freeze
  RUBY_ONLY = %i[extensions extension_registry converter converter_factory template_dir template_dirs
                 template_engine template_cache syntax_highlighters syntax_highlighter_factory
                 header_only parse_header_only catalog_assets].freeze
  @counts = Hash.new 0

  class << self
    attr_accessor :current

    def record data, options
      return unless current && !options[:parent]
      return unless RUBY_ONLY.none? {|key| options[key] }
      return unless Asciidoctor::Extensions.groups.empty?
      source = Array === data ? data.map {|line| line.chomp }.join("\n") : data
      return unless String === source && source.encoding == Encoding::UTF_8 && source.valid_encoding?
      attributes = plain_attributes options[:attributes]
      return unless attributes
      kept = {}
      KEPT.each {|key| kept[key] = options[key] unless options[key].nil? || key == :attributes }
      kept[:safe] = Asciidoctor::SafeMode.value_for_name kept[:safe] if Symbol === kept[:safe] || String === kept[:safe]
      kept[:attributes] = attributes unless attributes.empty?
      File.write ENV['RECORD_TO'], (JSON.generate test: current, n: (@counts[current] += 1), source: source, options: kept) + "\n", mode: 'a'
    end

    def plain_attributes attrs
      case attrs
      when nil then {}
      when Hash
        attrs.to_h {|k, v| [k.to_s, v] } if attrs.values.all? {|v| String === v || Integer === v || v.nil? || v == true || v == false }
      when Array then attrs.to_h {|e| k, _, v = e.partition '='; [k, v] }
      when String then attrs.gsub('\\ ', "\0").split.to_h {|e| k, _, v = e.partition '='; [k, v.tr("\0", ' ')] }
      end
    end
  end

  module Document
    def initialize data = nil, options = {}
      # Copied, because the constructor consumes its options; recorded before it can change them.
      CorpusRecorder.record data, options.dup
      super
    end
  end

  module Test
    def run(...)
      CorpusRecorder.current = %(#{self.class.name}/#{name})
      super
    ensure
      CorpusRecorder.current = nil
    end
  end
end

TracePoint.new(:end) do |tp|
  if defined?(Asciidoctor::Document) && Asciidoctor::Document.method_defined?(:convert) &&
      tp.self.equal?(Asciidoctor::Document) && !Asciidoctor::Document.include?(CorpusRecorder::Document)
    Asciidoctor::Document.prepend CorpusRecorder::Document
  end
end.enable

require 'minitest'
Minitest::Test.prepend CorpusRecorder::Test
