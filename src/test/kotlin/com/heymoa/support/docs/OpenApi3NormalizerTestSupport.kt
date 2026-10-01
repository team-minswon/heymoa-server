package com.heymoa.support.docs

import tools.jackson.databind.ObjectMapper
import tools.jackson.dataformat.yaml.YAMLFactory

internal val openApiYamlMapper = ObjectMapper(YAMLFactory())
