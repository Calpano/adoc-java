# What Asciidoctor makes of them with Rouge: python3 highlight.py 1 200 | ruby highlight.rb MAIN_LIB KEY [FILE]
# adds the HTML under a key to the JSON in FILE, or starts one.
require 'json'
lib, key, file = ARGV
$:.unshift lib
require 'asciidoctor'
require 'rouge'
cases = file ? (JSON.parse File.read file) : (JSON.parse $stdin.read).map {|it| { 'input' => it } }
cases.each {|it| it[key] = Asciidoctor.convert it['input'], safe: :safe, logger: false }
puts JSON.pretty_generate cases
